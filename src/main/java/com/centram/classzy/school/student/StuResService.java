package com.centram.classzy.school.student;

import java.sql.Date;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import com.centram.classzy.common.ApiException;
import com.centram.classzy.common.CurrentUser;
import com.centram.classzy.school.student.StuResDto.*;
import com.centram.classzy.school.student.StuDto.Child;

import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Student / parent Results area: results, report card and progress per term.
 * Everything is computed from the approved exam marks the school already holds (the same marks the teacher and school admin work with),
 * compared with the classmates in the section and the other sections of the same class.
 */
@Service
@Transactional(readOnly = true)
public class StuResService {
    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");

    private final JdbcTemplate jdbc;
    private final CurrentUser current;
    private final StuService stu;

    public StuResService(JdbcTemplate jdbc, CurrentUser current, StuService stu) { this.jdbc = jdbc; this.current = current; this.stu = stu; }

    private long inst() { return current.institutionId(); }
    private static double round1(double v) { return Math.round(v * 10.0) / 10.0; }
    private static String day(Date d) { return d == null ? null : d.toLocalDate().toString(); }
    private static long sec(Child c) { return c.sectionId() == null ? 0 : c.sectionId(); }
    private static long cls(Child c) { return c.classId() == null ? 0 : c.classId(); }

    // ------------------------------------------------------------------ data

    private record Pool(long student, long section, long subjectId, String subject, Long termId, long examId, String exam, LocalDate date, double marks, double max) {}

    /** Every approved mark of every active student in the child's class (all sections), so averages and ranks can be worked out. */
    private List<Pool> pool(Child c) {
        return jdbc.query("select mk.student_id, st.section_id, su.id, su.name, e.term_id, e.id, e.name, e.start_date, mk.marks, p.max_marks from school_exam_marks mk"
                + " join students st on st.id = mk.student_id and st.institution_id = ? and st.school_class_id = ? and st.active"
                + " join school_exam_results r on r.exam_id = mk.exam_id and r.subject_id = mk.subject_id and r.section_id = st.section_id and r.status = 'APPROVED'"
                + " join school_exams e on e.id = mk.exam_id and e.institution_id = ? join school_exam_papers p on p.exam_id = mk.exam_id and p.subject_id = mk.subject_id and p.class_id = ?"
                + " join subjects su on su.id = mk.subject_id where mk.marks is not null and p.max_marks > 0",
                (rs, n) -> new Pool(rs.getLong(1), rs.getLong(2), rs.getLong(3), rs.getString(4), (Long) rs.getObject(5), rs.getLong(6), rs.getString(7), rs.getDate(8) == null ? LocalDate.MIN : rs.getDate(8).toLocalDate(), rs.getDouble(9), rs.getDouble(10)),
                inst(), cls(c), inst(), cls(c));
    }

    private List<Object[]> scale() {
        return jdbc.query("select g.grade, g.marks_from, g.marks_to from grades g where g.grading_system_id = (select gs.id from grading_systems gs where gs.institution_id = ? and gs.active order by gs.id limit 1) order by g.marks_from",
                (rs, n) -> new Object[] { rs.getString(1), rs.getInt(2), rs.getInt(3) }, inst());
    }
    private static String gradeIn(List<Object[]> scale, Double pct) {
        if (pct == null) return null;
        int v = (int) Math.floor(pct + 0.5);
        for (Object[] g : scale) if (v >= (Integer) g[1] && v <= (Integer) g[2]) return (String) g[0];
        return null;
    }
    /** Pass mark in percent: the grading system's own value when it has one, otherwise 35. */
    private double passPct() {
        try {
            List<String> cols = jdbc.query("select column_name from information_schema.columns where table_name = 'grading_systems' and table_schema = current_schema() and column_name in ('pass_percentage', 'pass_percent', 'passing_percentage', 'pass_mark')", (rs, n) -> rs.getString(1));
            if (cols.isEmpty()) return 35;
            Double v = jdbc.query("select " + cols.get(0) + " from grading_systems where institution_id = ? and active order by id limit 1", (rs, n) -> rs.getObject(1) == null ? null : rs.getDouble(1), inst()).stream().findFirst().orElse(null);
            return v == null || v <= 0 || v > 100 ? 35 : v;
        } catch (DataAccessException e) { return 35; }
    }

    private record Term(long id, String name, LocalDate start, LocalDate end) {}
    private List<Term> allTerms() {
        return jdbc.query("select id, name, start_date, end_date from terms where institution_id = ? and active order by start_date", (rs, n) -> new Term(rs.getLong(1), rs.getString(2), rs.getDate(3).toLocalDate(), rs.getDate(4).toLocalDate()), inst());
    }
    private List<TermOpt> termOpts(List<Term> terms, Set<Long> withData) {
        return terms.stream().filter((t) -> withData.contains(t.id()) || (!LocalDate.now(IST).isBefore(t.start()) && !LocalDate.now(IST).isAfter(t.end()))).map((t) -> new TermOpt(t.id(), t.name(), t.start().toString(), t.end().toString(), withData.contains(t.id()))).toList();
    }

    /** Marks of one student/section grouped by term (id -> subject id -> [obtained, max]). */
    private static Map<Long, Map<Long, double[]>> byTerm(List<Pool> p, java.util.function.Predicate<Pool> who) {
        Map<Long, Map<Long, double[]>> m = new HashMap<>();
        for (Pool x : p) if (x.termId() != null && who.test(x)) { double[] a = m.computeIfAbsent(x.termId(), (k) -> new HashMap<>()).computeIfAbsent(x.subjectId(), (k) -> new double[2]); a[0] += x.marks(); a[1] += x.max(); }
        return m;
    }
    private static Double pctOf(double[] a) { return a[1] > 0 ? round1(a[0] * 100 / a[1]) : null; }
    private static Double overall(Map<Long, double[]> subj) {
        double o = 0, m = 0;
        for (double[] a : subj.values()) { o += a[0]; m += a[1]; }
        return m > 0 ? round1(o * 100 / m) : null;
    }

    private static String remark(Double p) {
        if (p == null) return "-";
        return p >= 90 ? "Excellent performance" : p >= 80 ? "Very good understanding" : p >= 70 ? "Good progress" : p >= 60 ? "Satisfactory, can improve" : p >= 40 ? "Needs more practice" : "Needs special attention";
    }
    private static String note(Double p) { return p == null ? null : p >= 90 ? "Outstanding performance" : p >= 75 ? "Consistent performance" : p >= 60 ? "Steady performance" : "Needs improvement"; }

    private record Ctx(Child c, List<Pool> pool, List<Term> terms, Set<Long> mine, Term term, List<Object[]> scale, double pass) {}
    private Ctx ctx(Long child, Long termId) {
        Child c = stu.pick(child);
        List<Pool> pool = pool(c);
        List<Term> terms = allTerms();
        Set<Long> mine = new HashSet<>();
        pool.stream().filter((x) -> x.student() == c.id() && x.termId() != null).forEach((x) -> mine.add(x.termId()));
        Term t = null;
        if (termId != null) t = terms.stream().filter((x) -> x.id() == termId).findFirst().orElseThrow(() -> ApiException.notFound("Term"));
        else t = terms.stream().filter(mine::contains).max(Comparator.comparing(Term::start)).orElse(null);
        return new Ctx(c, pool, terms, mine, t, scale(), passPct());
    }

    private List<SubjRes> subjectRows(Ctx x, long termId) {
        Map<Long, Map<Long, double[]>> me = byTerm(x.pool(), (p) -> p.student() == x.c().id());
        Map<Long, Map<Long, double[]>> sectionAll = new HashMap<>(), gradeAll = new HashMap<>();
        // per student per subject for the term, then averaged
        Map<Long, Map<Long, double[]>> perStudent = new HashMap<>(); // student -> subject -> [o, m]
        Map<Long, Long> sectionOf = new HashMap<>();
        for (Pool p : x.pool()) if (p.termId() != null && p.termId() == termId) { double[] a = perStudent.computeIfAbsent(p.student(), (k) -> new HashMap<>()).computeIfAbsent(p.subjectId(), (k) -> new double[2]); a[0] += p.marks(); a[1] += p.max(); sectionOf.put(p.student(), p.section()); }
        Map<Long, String> names = new LinkedHashMap<>();
        x.pool().stream().filter((p) -> p.termId() != null && p.termId() == termId && p.student() == x.c().id()).forEach((p) -> names.put(p.subjectId(), p.subject()));
        List<SubjRes> rows = new ArrayList<>();
        Map<Long, double[]> mine = me.getOrDefault(termId, Map.of());
        for (Map.Entry<Long, String> e : names.entrySet()) {
            double[] a = mine.get(e.getKey());
            Double p = pctOf(a);
            double s = 0, g = 0; int sn = 0, gn = 0;
            for (Map.Entry<Long, Map<Long, double[]>> st : perStudent.entrySet()) {
                double[] b = st.getValue().get(e.getKey());
                if (b == null || b[1] <= 0) continue;
                double bp = b[0] * 100 / b[1];
                g += bp; gn++;
                if (sectionOf.get(st.getKey()) == sec(x.c())) { s += bp; sn++; }
            }
            rows.add(new SubjRes(e.getKey(), e.getValue(), round1(a[1]), round1(a[0]), p, gradeIn(x.scale(), p), p != null && p >= x.pass() ? "Passed" : "Failed", sn == 0 ? null : round1(s / sn), gn == 0 ? null : round1(g / gn), remark(p)));
        }
        rows.sort(Comparator.comparing(SubjRes::subject));
        return rows;
    }
    private Totals totals(Ctx x, List<SubjRes> rows) {
        double o = rows.stream().mapToDouble(SubjRes::obtained).sum(), m = rows.stream().mapToDouble(SubjRes::max).sum();
        Double p = m > 0 ? round1(o * 100 / m) : null;
        return new Totals(round1(m), round1(o), p, gradeIn(x.scale(), p));
    }
    private List<GradeCount> dist(Ctx x, List<SubjRes> rows) {
        Map<String, Integer> m = new LinkedHashMap<>();
        for (Object[] g : x.scale().stream().sorted((a, b) -> (Integer) b[1] - (Integer) a[1]).toList()) m.put((String) g[0], 0);
        rows.forEach((r) -> { if (r.grade() != null) m.merge(r.grade(), 1, Integer::sum); });
        return m.entrySet().stream().map((e) -> new GradeCount(e.getKey(), e.getValue())).toList();
    }
    /** [rank, size] of the child within the section for a term, or null when the child has no marks. */
    private int[] rank(Ctx x, long termId) {
        Map<Long, double[]> tot = new HashMap<>();
        for (Pool p : x.pool()) if (p.termId() != null && p.termId() == termId && p.section() == sec(x.c())) { double[] a = tot.computeIfAbsent(p.student(), (k) -> new double[2]); a[0] += p.marks(); a[1] += p.max(); }
        double[] mine = tot.get(x.c().id());
        if (mine == null || mine[1] <= 0) return null;
        double my = mine[0] / mine[1];
        int better = 0;
        for (double[] a : tot.values()) if (a[1] > 0 && a[0] / a[1] > my + 1e-9) better++;
        return new int[] { better + 1, tot.size() };
    }
    private Term previous(Ctx x, Term t) { return x.terms().stream().filter((o) -> o.start().isBefore(t.start()) && x.mine().contains(o.id())).max(Comparator.comparing(Term::start)).orElse(null); }
    private List<Trend> trend(Ctx x) {
        Map<Long, Map<Long, double[]>> me = byTerm(x.pool(), (p) -> p.student() == x.c().id());
        List<Trend> out = new ArrayList<>();
        for (Term t : x.terms()) if (me.containsKey(t.id())) out.add(new Trend(t.id(), t.name() + " " + t.start().getYear() + "-" + String.valueOf(t.end().getYear()).substring(2), overall(me.get(t.id()))));
        return out;
    }

    // ------------------------------------------------------------------ public

    public List<TermOpt> terms(Long child) {
        Ctx x = ctx(child, null);
        return termOpts(x.terms(), x.mine());
    }

    public Overview overview(Long child, Long termId) {
        Ctx x = ctx(child, termId);
        List<TermOpt> opts = termOpts(x.terms(), x.mine());
        if (x.term() == null || !x.mine().contains(x.term().id())) return new Overview(x.c(), stu.yearName(), x.term() == null ? null : x.term().id(), x.term() == null ? null : x.term().name(), opts, false, null, null, null, null, 0, 0, 0, null, 0, null, trend(x), List.of(), List.of(), List.of());
        long t = x.term().id();
        List<SubjRes> rows = subjectRows(x, t);
        Totals tot = totals(x, rows);
        Term prev = previous(x, x.term());
        Double delta = null; Integer rankDelta = null;
        int[] r = rank(x, t);
        if (prev != null) {
            Double pp = overall(byTerm(x.pool(), (p) -> p.student() == x.c().id()).get(prev.id()));
            if (pp != null && tot.pct() != null) delta = round1(tot.pct() - pp);
            int[] pr = rank(x, prev.id());
            if (pr != null && r != null) rankDelta = pr[0] - r[0];
        }
        List<SubjRes> sorted = rows.stream().filter((s) -> s.pct() != null).sorted(Comparator.comparing(SubjRes::pct).reversed()).toList();
        int n = Math.min(3, sorted.size() / 2 == 0 ? sorted.size() : Math.min(3, sorted.size()));
        List<Bar> top = sorted.stream().limit(n).map((s) -> new Bar(s.subject(), s.pct())).toList();
        List<Bar> improve = sorted.stream().sorted(Comparator.comparing(SubjRes::pct)).limit(n).map((s) -> new Bar(s.subject(), s.pct())).toList();
        return new Overview(x.c(), stu.yearName(), t, x.term().name(), opts, true, tot.pct(), delta, tot.grade(), note(tot.pct()), rows.size(), (int) rows.stream().filter((s) -> s.result().equals("Passed")).count(), (int) rows.stream().filter((s) -> s.pct() != null && s.pct() >= 90).count(),
                r == null ? null : r[0], r == null ? 0 : r[1], rankDelta, trend(x), dist(x, rows), top, improve);
    }

    public Results results(Long child, Long termId) {
        Ctx x = ctx(child, termId);
        List<TermOpt> opts = termOpts(x.terms(), x.mine());
        if (x.term() == null || !x.mine().contains(x.term().id())) return new Results(x.term() == null ? null : x.term().id(), x.term() == null ? null : x.term().name(), opts, false, List.of(), new Totals(0, 0, null, null));
        List<SubjRes> rows = subjectRows(x, x.term().id());
        return new Results(x.term().id(), x.term().name(), opts, true, rows, totals(x, rows));
    }

    public Card reportCard(Long child, Long termId) {
        Ctx x = ctx(child, termId);
        List<TermOpt> opts = termOpts(x.terms(), x.mine());
        Child c = x.c();
        String classTeacher = jdbc.query("select t.full_name from sections s join teachers t on t.id = s.teacher_id where s.id = ?", (rs, n) -> rs.getString(1), sec(c)).stream().findFirst().orElse(null);
        String today = LocalDate.now(IST).format(DateTimeFormatter.ofPattern("dd MMM yyyy", Locale.ENGLISH));
        if (x.term() == null || !x.mine().contains(x.term().id())) return new Card(c, StuService.label(c), c.admissionNo(), classTeacher, stu.yearName(), x.term() == null ? null : x.term().id(), x.term() == null ? null : x.term().name(), opts, false, List.of(), new Totals(0, 0, null, null), null, null, 0, null, null, List.of(), List.of(), List.of(), null, today, false);
        long t = x.term().id();
        List<SubjRes> rows = subjectRows(x, t);
        Totals tot = totals(x, rows);
        Overview o = overview(child, t);
        int[] r = rank(x, t);
        int[] att = new int[2];
        jdbc.query("select status, count(*) from school_att_marks where student_id = ? and att_date between ? and ? group by status", (rs) -> {
            String s = rs.getString(1) == null ? "" : rs.getString(1).toUpperCase();
            att[1] += rs.getInt(2);
            if (s.equals("PRESENT") || s.equals("LATE") || s.startsWith("HALF")) att[0] += rs.getInt(2);
        }, c.id(), Date.valueOf(x.term().start()), Date.valueOf(x.term().end()));
        List<SubjRes> sorted = rows.stream().filter((s) -> s.pct() != null).sorted(Comparator.comparing(SubjRes::pct).reversed()).toList();
        List<String> strengths = new ArrayList<>(), improve = new ArrayList<>();
        sorted.stream().filter((s) -> s.pct() >= 80).limit(3).forEach((s) -> strengths.add("Strong performance in " + s.subject() + " (" + s.pct() + "%)"));
        if (att[1] > 0 && att[0] * 100.0 / att[1] >= 90) strengths.add("Good attendance (" + round1(att[0] * 100.0 / att[1]) + "%)");
        if (o.delta() != null && o.delta() > 0) strengths.add("Improved by " + o.delta() + "% compared with the previous term");
        sorted.stream().sorted(Comparator.comparing(SubjRes::pct)).filter((s) -> s.pct() < 80).limit(3).forEach((s) -> improve.add("Work on " + s.subject() + " (" + s.pct() + "%)" + (s.classAvg() != null && s.pct() < s.classAvg() ? ", below the class average of " + s.classAvg() + "%" : "")));
        if (att[1] > 0 && att[0] * 100.0 / att[1] < 85) improve.add("Improve attendance (" + round1(att[0] * 100.0 / att[1]) + "%)");
        String summary = c.name() + " scored " + tot.pct() + "% (grade " + tot.grade() + ") in " + x.term().name() + (r == null ? "" : ", ranking " + r[0] + " of " + r[1] + " in the section") + ". "
                + (sorted.isEmpty() ? "" : "The best subject is " + sorted.get(0).subject() + " and the one needing most attention is " + sorted.get(sorted.size() - 1).subject() + ".");
        return new Card(c, StuService.label(c), c.admissionNo(), classTeacher, stu.yearName(), t, x.term().name(), opts, true, rows, tot, o.delta(), r == null ? null : r[0], r == null ? 0 : r[1], o.rankDelta(),
                new Attend(att[0], att[1], att[1] == 0 ? null : round1(att[0] * 100.0 / att[1])), dist(x, rows), strengths, improve, summary, today, rows.stream().allMatch((s) -> s.result().equals("Passed")));
    }

    public Progress progress(Long child, Long termId, Long subjectId) {
        Ctx x = ctx(child, termId);
        List<TermOpt> opts = termOpts(x.terms(), x.mine());
        if (x.term() == null || !x.mine().contains(x.term().id())) return new Progress(x.term() == null ? null : x.term().id(), opts, trend(x), List.of(), null, null, List.of(), List.of(), List.of(), false);
        long t = x.term().id();
        List<SubjRes> rows = subjectRows(x, t);
        SubjRes pick = rows.stream().filter((s) -> subjectId != null && s.subjectId() == subjectId).findFirst().orElse(rows.isEmpty() ? null : rows.get(0));
        List<Trend> subjTrend = new ArrayList<>();
        List<Bar> assess = new ArrayList<>();
        if (pick != null) {
            Map<Long, Map<Long, double[]>> me = byTerm(x.pool(), (p) -> p.student() == x.c().id() && p.subjectId() == pick.subjectId());
            for (Term tm : x.terms()) if (me.containsKey(tm.id())) subjTrend.add(new Trend(tm.id(), tm.name() + " " + tm.start().getYear() + "-" + String.valueOf(tm.end().getYear()).substring(2), pctOf(me.get(tm.id()).get(pick.subjectId()))));
            TreeMap<LocalDate, Bar> ex = new TreeMap<>();
            for (Pool p : x.pool()) if (p.student() == x.c().id() && p.subjectId() == pick.subjectId() && p.termId() != null && p.termId() == t) ex.put(p.date().plusDays(p.examId() % 1000), new Bar(p.exam(), round1(p.marks() * 100 / p.max())));
            assess.addAll(ex.values());
        }
        List<CompareRow> cmp = rows.stream().map((s) -> new CompareRow(s.subject(), s.pct(), s.classAvg(), s.gradeAvg())).toList();
        return new Progress(t, opts, trend(x), rows.stream().map((s) -> new Bar(s.subject() + "|" + s.subjectId(), s.pct())).toList(), pick == null ? null : pick.subject(), pick == null ? null : pick.subjectId(), subjTrend, assess, cmp, true);
    }
}
