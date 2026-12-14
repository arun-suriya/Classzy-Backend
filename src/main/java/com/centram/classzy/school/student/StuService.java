package com.centram.classzy.school.student;

import java.sql.Date;
import java.sql.Time;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.centram.classzy.audit.AuditService;
import com.centram.classzy.common.ApiException;
import com.centram.classzy.common.CurrentUser;
import com.centram.classzy.common.FieldErrorsException;
import com.centram.classzy.common.WorkCalendar;
import com.centram.classzy.school.student.StuDto.*;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Student and parent portal. One service for both logins: a student sees their own record, a parent sees every child linked to them
 * (students.user_id / students.parent_user_id, set up under School Admin &gt; Students &gt; Login). Everything is read from the same tables the
 * school admin and teacher portals write, so a published timetable, approved result, assignment or announcement shows up here by itself.
 */
@Service
@Transactional
public class StuService {
    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private static final DateTimeFormatter HM = DateTimeFormatter.ofPattern("HH:mm");
    private static final DateTimeFormatter PRETTY = DateTimeFormatter.ofPattern("dd MMM yyyy");
    private static final List<Opt> LEAVE_TYPES = List.of(new Opt("MEDICAL", "Medical Leave"), new Opt("FAMILY", "Family Leave"), new Opt("FUNCTION", "Function / Event"), new Opt("TRAVEL", "Travel"), new Opt("OTHER", "Other"));

    private final JdbcTemplate jdbc;
    private final CurrentUser current;
    private final AuditService audit;

    public StuService(JdbcTemplate jdbc, CurrentUser current, AuditService audit) { this.jdbc = jdbc; this.current = current; this.audit = audit; }

    // ------------------------------------------------------------------ helpers

    private long inst() { return current.institutionId(); }
    private long uid() { return current.principal().userId(); }
    private static LocalDate today() { return LocalDate.now(IST); }
    private static String hm(Time t) { return t == null ? null : t.toLocalTime().format(HM); }
    private static String day(Date d) { return d == null ? null : d.toLocalDate().toString(); }
    private static String clip(String s, int max) { if (s == null) return null; String t = s.trim(); return t.isEmpty() ? null : (t.length() > max ? t.substring(0, max) : t); }
    private long count(String sql, Object... a) { Long n = jdbc.queryForObject(sql, Long.class, a); return n == null ? 0 : n; }
    private static double round1(double v) { return Math.round(v * 10.0) / 10.0; }
    private static String toText(String h) {
        if (h == null) return "";
        return h.replaceAll("(?i)<br\\s*/?>", "\n").replaceAll("(?i)</p>", "\n").replaceAll("<[^>]+>", "").replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&").trim();
    }
    private static String excerpt(String body) { String t = toText(body).replaceAll("\\s+", " "); return t.length() > 140 ? t.substring(0, 137) + "…" : t; }
    private static long sec(Child c) { return c.sectionId() == null ? 0 : c.sectionId(); }
    private static long cls(Child c) { return c.classId() == null ? 0 : c.classId(); }

    private List<Child> children() {
        long u = uid();
        return jdbc.query("select st.id, st.full_name, st.admission_no, st.section_id, st.school_class_id, c.name, s.name, coalesce(st.user_id = ?, false) from students st"
                + " left join school_classes c on c.id = st.school_class_id left join sections s on s.id = st.section_id"
                + " where st.institution_id = ? and st.active and (st.user_id = ? or st.parent_user_id = ?) order by st.full_name, st.id",
                (rs, n) -> new Child(rs.getLong(1), rs.getString(2), rs.getString(3), (Long) rs.getObject(4), (Long) rs.getObject(5), rs.getString(6), rs.getString(7), rs.getBoolean(8)), u, inst(), u, u);
    }

    Child pick(Long id) {
        List<Child> k = children();
        if (k.isEmpty()) throw ApiException.notFound("Student record");
        if (id == null) return k.get(0);
        return k.stream().filter((c) -> c.id() == id).findFirst().orElseThrow(() -> ApiException.notFound("Student"));
    }

    private boolean parent(Child c) { return !c.self(); }
    private String audienceFor(Child c) { return parent(c) ? "PARENTS" : "STUDENTS"; }
    String yearName() { return jdbc.query("select name from academic_years where institution_id = ? and active order by is_current desc, start_date desc limit 1", (rs, n) -> rs.getString(1), inst()).stream().findFirst().orElse(null); }
    String schoolName() { return jdbc.query("select name from institutions where id = ?", (rs, n) -> rs.getString(1), inst()).stream().findFirst().orElse(null); }
    private boolean holiday(LocalDate d) { return count("select count(*) from timetable_holidays where institution_id = ? and active and ? between start_date and end_date", inst(), Date.valueOf(d)) > 0; }
    private boolean offDay(LocalDate d) { return !WorkCalendar.load(jdbc, inst()).works(d); }
    private static LocalDate parseDate(String s, String field) {
        try { return LocalDate.parse(s == null ? "" : s.trim()); }
        catch (DateTimeParseException e) { Map<String, String> m = new LinkedHashMap<>(); m.put(field, "Pick a valid date."); throw new FieldErrorsException(m); }
    }

    // ------------------------------------------------------------------ who am I

    @Transactional(readOnly = true)
    public Me me() {
        List<Child> kids = children();
        String name = jdbc.query("select full_name from users where id = ?", (rs, n) -> rs.getString(1), uid()).stream().findFirst().orElse(null);
        boolean student = kids.stream().anyMatch(Child::self);
        return new Me(!kids.isEmpty(), student ? "STUDENT" : "PARENT", name, kids, schoolName(), yearName());
    }

    // ------------------------------------------------------------------ timetable

    private List<Period> periods(Child c, LocalDate d) {
        if (offDay(d) || holiday(d)) return List.of();
        LocalDate t = today();
        return jdbc.query("select sl.name, sl.start_time, sl.end_time, sl.slot_type, su.name, te.full_name, s.room from timetable_entries t"
                + " join timetable_slots sl on sl.id = t.slot_id join subjects su on su.id = t.subject_id join sections s on s.id = t.section_id left join teachers te on te.id = t.teacher_id"
                + " join timetable_publish p on p.section_id = s.id and p.status = 'PUBLISHED' where t.institution_id = ? and t.section_id = ? and t.dow = ? and sl.active order by sl.start_time",
                (rs, n) -> {
                    LocalTime now = LocalTime.now(IST), st = rs.getTime(2).toLocalTime(), en = rs.getTime(3).toLocalTime();
                    String status = d.isBefore(t) ? "COMPLETED" : d.isAfter(t) ? "UPCOMING" : !en.isAfter(now) ? "COMPLETED" : !st.isAfter(now) ? "ONGOING" : "UPCOMING";
                    return new Period(rs.getString(1), hm(rs.getTime(2)), hm(rs.getTime(3)), rs.getString(4), rs.getString(5), rs.getString(6), rs.getString(7), status);
                }, inst(), sec(c), d.getDayOfWeek().getValue());
    }

    @Transactional(readOnly = true)
    public DayView dayView(Long child, String date) {
        Child c = pick(child);
        LocalDate d = date == null || date.isBlank() ? today() : parseDate(date, "date");
        boolean off = offDay(d), hol = holiday(d);
        String note = hol ? jdbc.query("select name from timetable_holidays where institution_id = ? and active and ? between start_date and end_date limit 1", (rs, n) -> rs.getString(1), inst(), Date.valueOf(d)).stream().findFirst().orElse("Holiday") : off ? "No classes on this day." : null;
        return new DayView(d.toString(), !off && !hol, note, periods(c, d));
    }

    @Transactional(readOnly = true)
    public Week week(Long child) {
        Child c = pick(child);
        List<Slot> slots = jdbc.query("select id, name, start_time, end_time, slot_type from timetable_slots where institution_id = ? and active order by start_time, id",
                (rs, n) -> new Slot(rs.getLong(1), rs.getString(2), hm(rs.getTime(3)), hm(rs.getTime(4)), rs.getString(5)), inst());
        List<Cell> cells = jdbc.query("select t.dow, t.slot_id, su.name, te.full_name, s.room from timetable_entries t join subjects su on su.id = t.subject_id join sections s on s.id = t.section_id left join teachers te on te.id = t.teacher_id"
                + " join timetable_publish p on p.section_id = s.id and p.status = 'PUBLISHED' where t.institution_id = ? and t.section_id = ?",
                (rs, n) -> new Cell(rs.getInt(1), rs.getLong(2), rs.getString(3), rs.getString(4), rs.getString(5)), inst(), sec(c));
        return new Week(slots, cells, !cells.isEmpty());
    }

    @Transactional(readOnly = true)
    public List<ExamRow> examSchedule(Long child) {
        Child c = pick(child);
        LocalDate t = today();
        return jdbc.query("select e.id, e.name, su.name, p.exam_date, p.start_time, p.end_time, p.max_marks from school_exams e join school_exam_sections es on es.exam_id = e.id and es.section_id = ?"
                + " join school_exam_papers p on p.exam_id = e.id and p.class_id = ? join subjects su on su.id = p.subject_id where e.institution_id = ? and e.status = 'PUBLISHED' and p.exam_date is not null order by p.exam_date, p.start_time limit 200",
                (rs, n) -> new ExamRow(rs.getLong(1), rs.getString(2), rs.getString(3), day(rs.getDate(4)), hm(rs.getTime(5)), hm(rs.getTime(6)), (int) Math.round(rs.getDouble(7)), rs.getDate(4).toLocalDate().isBefore(t)), sec(c), cls(c), inst());
    }

    // ------------------------------------------------------------------ attendance and leave

    private record Policy(int min, boolean late, boolean leave) {}
    private Policy policy() {
        return jdbc.query("select min_attendance_pct, count_late, count_on_leave from attendance_settings where institution_id = ?", (rs, n) -> new Policy(rs.getInt(1), rs.getBoolean(2), rs.getBoolean(3)), inst()).stream().findFirst().orElse(new Policy(75, true, true));
    }
    private LocalDate yearStart() {
        return jdbc.query("select start_date from academic_years where institution_id = ? and active order by is_current desc, start_date desc limit 1", (rs, n) -> rs.getDate(1).toLocalDate(), inst()).stream().findFirst().orElse(LocalDate.of(today().getYear(), 1, 1));
    }
    /** [present, absent, late, on leave] between two dates. */
    private int[] counts(long studentId, LocalDate from, LocalDate to) {
        int[] r = new int[4];
        jdbc.query("select status, count(*) from school_att_marks where student_id = ? and att_date between ? and ? group by status", (rs) -> {
            switch (rs.getString(1)) { case "PRESENT" -> r[0] += rs.getInt(2); case "ABSENT" -> r[1] += rs.getInt(2); case "LATE" -> r[2] += rs.getInt(2); case "ON_LEAVE" -> r[3] += rs.getInt(2); default -> { } }
        }, studentId, Date.valueOf(from), Date.valueOf(to));
        return r;
    }
    private Double pct(int[] c, Policy p) {
        int total = c[0] + c[1] + c[2] + c[3];
        if (total == 0) return null;
        int ok = c[0] + (p.late() ? c[2] : 0) + (p.leave() ? c[3] : 0);
        return round1(ok * 100.0 / total);
    }

    private List<Leave> leaves(long studentId) {
        return jdbc.query("select id, leave_type, from_date, to_date, reason, status, decided_by from school_att_leaves where student_id = ? order by from_date desc, id desc limit 50",
                (rs, n) -> new Leave(rs.getLong(1), rs.getString(2), label(rs.getString(2)), day(rs.getDate(3)), day(rs.getDate(4)), rs.getString(5), rs.getString(6), rs.getString(7)), studentId);
    }
    private static String label(String code) { return LEAVE_TYPES.stream().filter((o) -> o.code().equals(code)).map(Opt::label).findFirst().orElse(code); }

    @Transactional(readOnly = true)
    public Attendance attendance(Long child, String month) {
        Child c = pick(child);
        YearMonth ym;
        try { ym = month == null || month.isBlank() ? YearMonth.from(today()) : YearMonth.parse(month.trim()); } catch (DateTimeParseException e) { throw ApiException.badRequest("Pick a valid month."); }
        Policy p = policy();
        int[] all = counts(c.id(), yearStart(), today());
        Double pc = pct(all, p);
        List<AttDay> days = jdbc.query("select att_date, status, remarks from school_att_marks where student_id = ? and att_date between ? and ? order by att_date",
                (rs, n) -> new AttDay(day(rs.getDate(1)), rs.getString(2), rs.getString(3)), c.id(), Date.valueOf(ym.atDay(1)), Date.valueOf(ym.atEndOfMonth()));
        int mp = 0, ma = 0;
        for (AttDay d : days) { if ("ABSENT".equals(d.status())) ma++; else if (!"ON_LEAVE".equals(d.status())) mp++; }
        return new Attendance(ym.toString(), all[0], all[1], all[2], all[3], all[0] + all[1] + all[2] + all[3], pc, p.min(), pc != null && pc < p.min(), days, mp, ma, leaves(c.id()));
    }

    @Transactional(readOnly = true)
    public LeaveOptions leaveOptions(Long child) { Child c = pick(child); return new LeaveOptions(LEAVE_TYPES, leaves(c.id())); }

    public Map<String, Object> applyLeave(Long child, LeaveBody b) {
        Child c = pick(child);
        Map<String, String> e = new LinkedHashMap<>();
        String type = b.type() == null ? "" : b.type().trim().toUpperCase();
        if (LEAVE_TYPES.stream().noneMatch((o) -> o.code().equals(type))) e.put("type", "Choose a leave type.");
        LocalDate from = null, to = null;
        try { from = LocalDate.parse(b.from() == null ? "" : b.from().trim()); } catch (DateTimeParseException x) { e.put("from", "Pick the first day of leave."); }
        try { to = LocalDate.parse(b.to() == null ? "" : b.to().trim()); } catch (DateTimeParseException x) { e.put("to", "Pick the last day of leave."); }
        String reason = clip(b.reason(), 500);
        if (reason == null) e.put("reason", "Tell the school why.");
        if (from != null && to != null) {
            if (to.isBefore(from)) e.put("to", "The last day can't be before the first day.");
            else if (from.isBefore(today().minusDays(7))) e.put("from", "Leave can only be requested for the last 7 days or later.");
            else if (to.isAfter(from.plusDays(60))) e.put("to", "A request can cover up to 60 days.");
            else if (to.isAfter(today().plusYears(1))) e.put("to", "Pick a date within the next year.");
            else if (count("select count(*) from school_att_leaves where student_id = ? and status in ('PENDING', 'APPROVED') and from_date <= ? and to_date >= ?", c.id(), Date.valueOf(to), Date.valueOf(from)) > 0) e.put("from", "There is already a leave request for these dates.");
        }
        if (!e.isEmpty()) throw new FieldErrorsException(e);
        Long id = jdbc.queryForObject("insert into school_att_leaves (institution_id, student_id, leave_type, from_date, to_date, reason, created_by) values (?, ?, ?, ?, ?, ?, ?) returning id", Long.class,
                inst(), c.id(), type, Date.valueOf(from), Date.valueOf(to), reason, current.principal().email());
        audit.record("LEAVE_REQUESTED", "LEAVE", id, inst(), "Leave requested for " + c.name() + " (" + from + " to " + to + ") from the " + (c.self() ? "student" : "parent") + " portal");
        return Map.of("id", id);
    }

    public void cancelLeave(Long child, Long id) {
        Child c = pick(child);
        List<String> st = jdbc.query("select status from school_att_leaves where id = ? and student_id = ?", (rs, n) -> rs.getString(1), id, c.id());
        if (st.isEmpty()) throw ApiException.notFound("Leave request");
        if (!"PENDING".equals(st.get(0))) throw ApiException.conflict("Only a request that is still waiting for a decision can be cancelled. Ask the school office to change the rest.");
        jdbc.update("update school_att_leaves set status = 'CANCELLED', decided_by = ?, decided_at = now() where id = ?", current.principal().email(), id);
        audit.record("LEAVE_CANCELLED", "LEAVE", id, inst(), "Leave request cancelled for " + c.name() + " from the portal");
    }

    // ------------------------------------------------------------------ assignments and homework

    private static final String WORK_A = "select 'ASSIGNMENT', a.id, a.title, a.description, su.name, a.due_date, a.max_marks, x.marks, (x.assignment_id is not null), a.file_id, f.file_name from school_assignments a"
            + " join subjects su on su.id = a.subject_id left join school_assignment_submissions x on x.assignment_id = a.id and x.student_id = ? left join school_files f on f.id = a.file_id"
            + " where a.institution_id = ? and a.section_id = ? and a.status = 'PUBLISHED'";
    private static final String WORK_H = "select 'HOMEWORK', h.id, h.title, h.description, su.name, h.due_date, null::numeric, null::numeric, false, h.file_id, f.file_name from school_homework h"
            + " join subjects su on su.id = h.subject_id left join school_files f on f.id = h.file_id where h.institution_id = ? and h.section_id = ? and h.status = 'PUBLISHED'";

    private Work work(java.sql.ResultSet rs, boolean full) throws java.sql.SQLException {
        String kind = rs.getString(1);
        LocalDate due = rs.getDate(6).toLocalDate();
        boolean submitted = rs.getBoolean(9);
        Object marks = rs.getObject(8);
        String status = marks != null ? "GRADED" : submitted ? "SUBMITTED" : due.isBefore(today()) ? "OVERDUE" : "PENDING";
        Object max = rs.getObject(7);
        return new Work(kind, rs.getLong(2), rs.getString(3), full ? rs.getString(4) : null, rs.getString(5), due.toString(), max == null ? null : (int) Math.round(((Number) max).doubleValue()),
                marks == null ? null : ((Number) marks).doubleValue(), status, (Long) rs.getObject(10), rs.getString(11));
    }

    @Transactional(readOnly = true)
    public WorkList work(Long child, String tab) {
        Child c = pick(child);
        List<Work> all = new ArrayList<>(jdbc.query(WORK_A + " order by a.due_date desc limit 200", (rs, n) -> work(rs, false), c.id(), inst(), sec(c)));
        all.addAll(jdbc.query(WORK_H + " order by h.due_date desc limit 200", (rs, n) -> work(rs, false), inst(), sec(c)));
        all.sort(Comparator.comparing(Work::dueDate).reversed());
        int pending = (int) all.stream().filter((w) -> w.status().equals("PENDING") || w.status().equals("OVERDUE")).count();
        int submitted = (int) all.stream().filter((w) -> w.status().equals("SUBMITTED") || w.status().equals("GRADED")).count();
        String t = tab == null ? "ALL" : tab.trim().toUpperCase();
        List<Work> out = switch (t) {
            case "PENDING" -> all.stream().filter((w) -> w.status().equals("PENDING") || w.status().equals("OVERDUE")).sorted(Comparator.comparing(Work::dueDate)).toList();
            case "SUBMITTED" -> all.stream().filter((w) -> w.status().equals("SUBMITTED") || w.status().equals("GRADED")).toList();
            default -> all;
        };
        return new WorkList(pending, submitted, out);
    }

    @Transactional(readOnly = true)
    public Work workDetail(Long child, String kind, Long id) {
        Child c = pick(child);
        boolean hw = "HOMEWORK".equalsIgnoreCase(kind);
        List<Work> r = hw ? jdbc.query(WORK_H + " and h.id = ?", (rs, n) -> work(rs, true), inst(), sec(c), id)
                : jdbc.query(WORK_A + " and a.id = ?", (rs, n) -> work(rs, true), c.id(), inst(), sec(c), id);
        if (r.isEmpty()) throw ApiException.notFound(hw ? "Homework" : "Assignment");
        return r.get(0);
    }

    // ------------------------------------------------------------------ results

    private List<Object[]> gradeScale() {
        return jdbc.query("select g.grade, g.marks_from, g.marks_to from grades g where g.grading_system_id = (select gs.id from grading_systems gs where gs.institution_id = ? and gs.active order by gs.id limit 1) order by g.marks_from",
                (rs, n) -> new Object[] { rs.getString(1), rs.getInt(2), rs.getInt(3) }, inst());
    }
    private static String gradeIn(List<Object[]> scale, Double pct) {
        if (pct == null) return null;
        int v = (int) Math.floor(pct + 0.5);
        for (Object[] g : scale) if (v >= (Integer) g[1] && v <= (Integer) g[2]) return (String) g[0];
        return null;
    }

    private static final String MARKS = "from school_exam_marks mk join school_exam_results r on r.exam_id = mk.exam_id and r.subject_id = mk.subject_id and r.section_id = ? and r.status = 'APPROVED'"
            + " join school_exams e on e.id = mk.exam_id and e.institution_id = ? join school_exam_papers p on p.exam_id = mk.exam_id and p.subject_id = mk.subject_id and p.class_id = ? join subjects su on su.id = mk.subject_id"
            + " where mk.student_id = ? and mk.marks is not null and p.max_marks > 0";

    @Transactional(readOnly = true)
    public Results results(Long child, Long termId) {
        Child c = pick(child);
        List<Opt> terms = jdbc.query("select t.id, t.name from terms t where t.institution_id = ? and t.end_date >= (select coalesce(min(start_date), date '2000-01-01') from academic_years where institution_id = ? and active) order by t.start_date",
                (rs, n) -> new Opt(String.valueOf(rs.getLong(1)), rs.getString(2)), inst(), inst());
        String termName = null;
        if (termId != null) { termName = terms.stream().filter((o) -> o.code().equals(String.valueOf(termId))).map(Opt::label).findFirst().orElse(null); if (termName == null) throw ApiException.notFound("Term"); }
        List<Object> a = new ArrayList<>(List.of(sec(c), inst(), cls(c), c.id()));
        String where = "";
        if (termId != null) { where = " and e.term_id = ?"; a.add(termId); }
        Map<String, List<ExamPart>> bySubject = new LinkedHashMap<>();
        jdbc.query("select su.name, e.name, e.start_date, mk.marks, p.max_marks " + MARKS + where + " order by su.name, e.start_date", (rs) -> {
            bySubject.computeIfAbsent(rs.getString(1), (k) -> new ArrayList<>()).add(new ExamPart(rs.getString(2), day(rs.getDate(3)), rs.getDouble(4), rs.getDouble(5)));
        }, a.toArray());
        List<Object[]> scale = gradeScale();
        List<ResultRow> rows = new ArrayList<>();
        double to = 0, tm = 0;
        for (Map.Entry<String, List<ExamPart>> e : bySubject.entrySet()) {
            double o = 0, m = 0;
            for (ExamPart x : e.getValue()) { o += x.obtained(); m += x.max(); }
            Double p = m > 0 ? round1(o * 100 / m) : null;
            rows.add(new ResultRow(e.getKey(), round1(o), round1(m), p, gradeIn(scale, p), e.getValue()));
            to += o; tm += m;
        }
        Double overall = tm > 0 ? round1(to * 100 / tm) : null;
        return new Results(termId, termName, terms, rows, overall, gradeIn(scale, overall), round1(to), round1(tm), !rows.isEmpty());
    }

    @Transactional(readOnly = true)
    public List<ProgressPoint> progress(Long child) {
        Child c = pick(child);
        return jdbc.query("select e.name, e.start_date, avg(mk.marks / p.max_marks * 100) " + MARKS + " group by e.id, e.name, e.start_date order by e.start_date",
                (rs, n) -> new ProgressPoint(rs.getString(1), day(rs.getDate(2)), round1(rs.getDouble(3))), sec(c), inst(), cls(c), c.id());
    }

    @Transactional(readOnly = true)
    Double attendancePct(Child c) { return pct(counts(c.id(), yearStart(), today()), policy()); }

    // ------------------------------------------------------------------ academics and profile

    @Transactional(readOnly = true)
    public Academics academics(Long child) {
        Child c = pick(child);
        Map<Long, Double> avg = new LinkedHashMap<>();
        jdbc.query("select mk.subject_id, avg(mk.marks / p.max_marks * 100) " + MARKS + " group by mk.subject_id", (rs) -> { avg.put(rs.getLong(1), rs.getDouble(2)); }, sec(c), inst(), cls(c), c.id());
        List<Object[]> scale = gradeScale();
        List<SubjectRow> subjects = jdbc.query("select su.id, su.name, string_agg(distinct te.full_name, ', '), count(t.id) from class_subjects cs join subjects su on su.id = cs.subject_id"
                + " left join timetable_entries t on t.section_id = ? and t.subject_id = su.id left join teachers te on te.id = t.teacher_id where cs.class_id = ? group by su.id, su.name order by su.name",
                (rs, n) -> { Double p = avg.get(rs.getLong(1)); Double pr = p == null ? null : round1(p); return new SubjectRow(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getInt(4), pr, gradeIn(scale, pr)); }, sec(c), cls(c));
        Object[] s = jdbc.query("select coalesce(s.room, ''), (select t.full_name from teachers t where t.id = s.teacher_id) from sections s where s.id = ?", (rs, n) -> new Object[] { rs.getString(1), rs.getString(2) }, sec(c)).stream().findFirst().orElse(new Object[] { "", null });
        int mates = (int) count("select count(*) from students where institution_id = ? and section_id = ? and active", inst(), sec(c));
        return new Academics(label(c), (String) s[1], (String) s[0], mates, subjects);
    }

    static String label(Child c) { return c.className() == null ? "—" : c.className() + (c.sectionName() == null ? "" : " – " + c.sectionName()); }

    static String val(Map<String, Object> r, String... keys) {
        for (String k : keys) {
            Object v = r.get(k);
            if (v == null || v.toString().isBlank()) continue;
            if (v instanceof Date d) return d.toLocalDate().format(PRETTY);
            if (v instanceof java.sql.Timestamp t) return t.toLocalDateTime().toLocalDate().format(PRETTY);
            return v.toString().trim();
        }
        return null;
    }
    private static void add(List<Field> out, String label, Map<String, Object> r, String... keys) { String v = val(r, keys); if (v != null) out.add(new Field(label, v)); }

    @Transactional(readOnly = true)
    public Profile profile(Long child) {
        Child c = pick(child);
        List<Map<String, Object>> rows = jdbc.queryForList("select * from students where id = ?", c.id());
        Map<String, Object> r = rows.isEmpty() ? Map.of() : rows.get(0);
        List<Field> ov = new ArrayList<>(), pe = new ArrayList<>(), gu = new ArrayList<>(), me = new ArrayList<>(), em = new ArrayList<>();
        ov.add(new Field("Full Name", c.name()));
        if (c.admissionNo() != null) ov.add(new Field("Student ID", c.admissionNo()));
        ov.add(new Field("Class", label(c)));
        add(ov, "Roll No", r, "roll_no", "roll_number");
        add(ov, "Date of Birth", r, "date_of_birth", "dob", "birth_date");
        add(ov, "Gender", r, "gender");
        add(ov, "Nationality", r, "nationality");
        add(ov, "Blood Group", r, "blood_group");
        add(pe, "Date of Birth", r, "date_of_birth", "dob", "birth_date");
        add(pe, "Gender", r, "gender");
        add(pe, "Nationality", r, "nationality");
        add(pe, "Religion", r, "religion");
        add(pe, "Blood Group", r, "blood_group");
        add(pe, "Admission Date", r, "admission_date");
        add(pe, "Address", r, "address", "address_line1", "address_line_1");
        add(pe, "City", r, "city");
        add(pe, "State", r, "state");
        add(pe, "PIN Code", r, "pin_code", "pincode", "postal_code");
        add(pe, "Phone", r, "phone", "mobile");
        add(pe, "Email", r, "email");
        add(gu, "Guardian", r, "guardian_name");
        add(gu, "Relation", r, "guardian_relation");
        add(gu, "Guardian Phone", r, "guardian_phone");
        add(gu, "Guardian Email", r, "guardian_email");
        add(gu, "Father's Name", r, "father_name");
        add(gu, "Father's Phone", r, "father_phone");
        add(gu, "Mother's Name", r, "mother_name");
        add(gu, "Mother's Phone", r, "mother_phone");
        add(me, "Medical Conditions", r, "medical_conditions", "medical_info", "medical_notes");
        add(me, "Allergies", r, "allergies");
        add(me, "Blood Group", r, "blood_group");
        add(em, "Contact Name", r, "emergency_contact_name", "emergency_name");
        add(em, "Relation", r, "emergency_contact_relation", "emergency_relation");
        add(em, "Contact Phone", r, "emergency_contact_phone", "emergency_phone");
        return new Profile(c, label(c), yearName(), schoolName(), ov, pe, gu, me, em);
    }

    // ------------------------------------------------------------------ announcements

    private static final String ANN = "select a.id, a.title, a.body, a.publish_date, coalesce(t.full_name, 'School'), a.category, a.file_id, f.file_name, (r.item_id is null), (a.teacher_id is not null)"
            + " from school_announcements a left join teachers t on t.id = a.teacher_id left join school_files f on f.id = a.file_id left join stu_reads r on r.user_id = ? and r.source = 'A' and r.item_id = a.id"
            + " where a.institution_id = ? and a.status = 'PUBLISHED' and a.publish_date <= ? and ((a.teacher_id is null and a.audience in ('EVERYONE', ?)) or (a.teacher_id is not null and a.section_id = ? and a.target in ('BOTH', ?)))";

    private List<Object> annArgs(Child c) { return new ArrayList<>(List.of(uid(), inst(), Date.valueOf(today()), audienceFor(c), sec(c), audienceFor(c))); }

    private AnnRow annRow(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new AnnRow(rs.getLong(1), rs.getString(2), excerpt(rs.getString(3)), day(rs.getDate(4)), rs.getString(5), rs.getString(6), (Long) rs.getObject(7), rs.getString(8), rs.getBoolean(9), rs.getBoolean(10));
    }

    @Transactional(readOnly = true)
    public List<AnnRow> announcements(Long child, String q, int limit) {
        Child c = pick(child);
        List<Object> a = annArgs(c);
        StringBuilder sql = new StringBuilder(ANN);
        String needle = clip(q, 100);
        if (needle != null) { sql.append(" and (lower(a.title) like ? or lower(a.body) like ?)"); String l = "%" + needle.toLowerCase() + "%"; a.add(l); a.add(l); }
        sql.append(" order by a.publish_date desc, a.id desc limit ").append(Math.min(Math.max(limit, 1), 100));
        return jdbc.query(sql.toString(), (rs, n) -> annRow(rs), a.toArray());
    }

    public AnnDetail announcement(Long child, Long id) {
        Child c = pick(child);
        List<Object> a = annArgs(c);
        a.add(id);
        List<Object[]> r = jdbc.query(ANN.replace("a.title,", "a.title,") + " and a.id = ?", (rs, n) -> new Object[] { annRow(rs), rs.getString(3) }, a.toArray());
        if (r.isEmpty()) throw ApiException.notFound("Announcement");
        jdbc.update("insert into stu_reads (user_id, source, item_id) values (?, 'A', ?) on conflict do nothing", uid(), id);
        AnnRow row = (AnnRow) r.get(0)[0];
        return new AnnDetail(row, toText((String) r.get(0)[1]));
    }

    // ------------------------------------------------------------------ messages

    private static final String MSG = "select m.id, m.direction, case when m.direction = 'OUT' then m.sender_label else coalesce(t.full_name, 'Class teacher') end, m.subject, m.body, m.created_at, (m.direction = 'OUT' and r.item_id is null), m.recipient_teacher_id"
            + " from tch_messages m left join teachers t on t.id = m.recipient_teacher_id left join stu_reads r on r.user_id = ? and r.source = 'M' and r.item_id = m.id where m.institution_id = ? and m.kind = 'PARENT' and m.student_id = ?";

    private MsgRow msgRow(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new MsgRow(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), excerpt(rs.getString(5)), rs.getTimestamp(6).toInstant().toString(), rs.getBoolean(7), (Long) rs.getObject(8));
    }

    @Transactional(readOnly = true)
    public List<MsgRow> messages(Long child, String box) {
        Child c = pick(child);
        String dir = "SENT".equalsIgnoreCase(box) ? "IN" : "OUT";
        return jdbc.query(MSG + " and m.direction = ? order by m.created_at desc, m.id desc limit 100", (rs, n) -> msgRow(rs), uid(), inst(), c.id(), dir);
    }

    public MsgDetail message(Long child, Long id) {
        Child c = pick(child);
        List<Object[]> r = jdbc.query(MSG + " and m.id = ?", (rs, n) -> new Object[] { msgRow(rs), rs.getString(5) }, uid(), inst(), c.id(), id);
        if (r.isEmpty()) throw ApiException.notFound("Message");
        jdbc.update("insert into stu_reads (user_id, source, item_id) values (?, 'M', ?) on conflict do nothing", uid(), id);
        return new MsgDetail((MsgRow) r.get(0)[0], (String) r.get(0)[1]);
    }

    @Transactional(readOnly = true)
    public List<Teacher> teachers(Long child) {
        Child c = pick(child);
        return jdbc.query("select t.id, t.full_name, string_agg(distinct su.name, ', '), coalesce(sec.teacher_id = t.id, false) from teachers t join sections sec on sec.id = ?"
                + " left join timetable_entries te on te.teacher_id = t.id and te.section_id = sec.id left join subjects su on su.id = te.subject_id where t.institution_id = ? and t.active and (te.id is not null or sec.teacher_id = t.id)"
                + " group by t.id, t.full_name, sec.teacher_id order by 4 desc, 2",
                (rs, n) -> new Teacher(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getBoolean(4)), sec(c), inst());
    }

    public Map<String, Object> send(Long child, MsgBody b) {
        Child c = pick(child);
        Map<String, String> e = new LinkedHashMap<>();
        String subject = clip(b.subject(), 200), body = clip(b.body(), 2000);
        if (b.teacherId() == null || teachers(child).stream().noneMatch((t) -> t.id() == b.teacherId())) e.put("teacherId", "Choose one of the teachers.");
        if (subject == null) e.put("subject", "Required.");
        if (body == null) e.put("body", "Write your message.");
        if (!e.isEmpty()) throw new FieldErrorsException(e);
        String who = jdbc.query("select full_name from users where id = ?", (rs, n) -> rs.getString(1), uid()).stream().findFirst().orElse("Family");
        String label = c.self() ? c.name() + " (student)" : who + " (parent of " + c.name() + ")";
        Long id = jdbc.queryForObject("insert into tch_messages (institution_id, kind, direction, sender_label, recipient_teacher_id, student_id, subject, body) values (?, 'PARENT', 'IN', ?, ?, ?, ?, ?) returning id", Long.class,
                inst(), label, b.teacherId(), c.id(), subject, body);
        return Map.of("id", id);
    }

    // ------------------------------------------------------------------ calendar, home, alerts

    private List<Item> items(Child c, LocalDate from, LocalDate to) {
        List<Item> out = new ArrayList<>(jdbc.query("select title, event_date, coalesce(end_date, event_date), start_time, location, category from school_events where institution_id = ? and event_date <= ? and coalesce(end_date, event_date) >= ? and audience <> 'STAFF' order by event_date, start_time nulls first",
                (rs, n) -> new Item(rs.getString(1), day(rs.getDate(2)), day(rs.getDate(3)), hm(rs.getTime(4)), rs.getString(5), rs.getString(6) == null ? "EVENT" : rs.getString(6)), inst(), Date.valueOf(to), Date.valueOf(from)));
        out.addAll(jdbc.query("select name, start_date, end_date from timetable_holidays where institution_id = ? and active and start_date <= ? and end_date >= ?",
                (rs, n) -> new Item(rs.getString(1), day(rs.getDate(2)), day(rs.getDate(3)), null, null, "HOLIDAY"), inst(), Date.valueOf(to), Date.valueOf(from)));
        out.addAll(jdbc.query("select su.name || ' – ' || e.name, p.exam_date, p.start_time, p.end_time from school_exams e join school_exam_sections es on es.exam_id = e.id and es.section_id = ? join school_exam_papers p on p.exam_id = e.id and p.class_id = ?"
                + " join subjects su on su.id = p.subject_id where e.institution_id = ? and e.status = 'PUBLISHED' and p.exam_date between ? and ?",
                (rs, n) -> new Item(rs.getString(1), day(rs.getDate(2)), day(rs.getDate(2)), hm(rs.getTime(3)), null, "TEST"), sec(c), cls(c), inst(), Date.valueOf(from), Date.valueOf(to)));
        out.addAll(jdbc.query("select a.title || ' (' || su.name || ')', a.due_date from school_assignments a join subjects su on su.id = a.subject_id where a.institution_id = ? and a.section_id = ? and a.status = 'PUBLISHED' and a.due_date between ? and ?",
                (rs, n) -> new Item(rs.getString(1), day(rs.getDate(2)), day(rs.getDate(2)), null, null, "ASSIGNMENT"), inst(), sec(c), Date.valueOf(from), Date.valueOf(to)));
        out.addAll(jdbc.query("select h.title || ' (' || su.name || ')', h.due_date from school_homework h join subjects su on su.id = h.subject_id where h.institution_id = ? and h.section_id = ? and h.status = 'PUBLISHED' and h.due_date between ? and ?",
                (rs, n) -> new Item(rs.getString(1), day(rs.getDate(2)), day(rs.getDate(2)), null, null, "HOMEWORK"), inst(), sec(c), Date.valueOf(from), Date.valueOf(to)));
        out.addAll(jdbc.query("select 'Meeting with ' || coalesce(t.full_name, 'teacher'), m.meeting_date, m.start_time, m.place from tch_meetings m left join teachers t on t.id = m.teacher_id where m.institution_id = ? and m.student_id = ? and m.status = 'SCHEDULED' and m.meeting_date between ? and ?",
                (rs, n) -> new Item(rs.getString(1), day(rs.getDate(2)), day(rs.getDate(2)), hm(rs.getTime(3)), rs.getString(4), "MEETING"), inst(), c.id(), Date.valueOf(from), Date.valueOf(to)));
        out.sort(Comparator.comparing(Item::date).thenComparing((i) -> i.time() == null ? "" : i.time()));
        return out;
    }

    @Transactional(readOnly = true)
    public List<Item> calendar(Long child, String month) {
        Child c = pick(child);
        YearMonth ym;
        try { ym = month == null || month.isBlank() ? YearMonth.from(today()) : YearMonth.parse(month.trim()); } catch (DateTimeParseException e) { throw ApiException.badRequest("Pick a valid month."); }
        return items(c, ym.atDay(1), ym.atEndOfMonth());
    }

    @Transactional(readOnly = true)
    public Home home(Long child) {
        Child c = pick(child);
        LocalDate t = today();
        boolean school = !offDay(t) && !holiday(t);
        List<Period> today = periods(c, t);
        int done = (int) today.stream().filter((p) -> p.status().equals("COMPLETED")).count();
        int pending = (int) count("select count(*) from school_assignments a where a.institution_id = ? and a.section_id = ? and a.status = 'PUBLISHED' and a.due_date >= ? and not exists (select 1 from school_assignment_submissions x where x.assignment_id = a.id and x.student_id = ?)",
                inst(), sec(c), Date.valueOf(t), c.id())
                + (int) count("select count(*) from school_homework h where h.institution_id = ? and h.section_id = ? and h.status = 'PUBLISHED' and h.due_date >= ?", inst(), sec(c), Date.valueOf(t));
        int tests = (int) count("select count(*) from school_exams e join school_exam_sections es on es.exam_id = e.id and es.section_id = ? join school_exam_papers p on p.exam_id = e.id and p.class_id = ? where e.institution_id = ? and e.status = 'PUBLISHED' and p.exam_date between ? and ?",
                sec(c), cls(c), inst(), Date.valueOf(t), Date.valueOf(t.plusDays(7)));
        String leaveNote = null;
        for (Leave l : leaves(c.id())) {
            if ("APPROVED".equals(l.status()) && !LocalDate.parse(l.from()).isAfter(t) && !LocalDate.parse(l.to()).isBefore(t)) { leaveNote = "On leave until " + LocalDate.parse(l.to()).format(PRETTY); break; }
            if ("PENDING".equals(l.status()) && leaveNote == null) leaveNote = "1 request pending";
        }
        Policy p = policy();
        Double ap = pct(counts(c.id(), yearStart(), t), p);
        List<Item> upcoming = items(c, t, t.plusDays(14));
        List<Task> tasks = new ArrayList<>();
        for (Work w : work(child, "PENDING").items()) if (!LocalDate.parse(w.dueDate()).isBefore(t)) tasks.add(new Task(w.kind(), w.id(), w.title(), w.subject(), w.dueDate(), null, w.status()));
        for (Item i : upcoming) if (i.category().equals("TEST") || i.category().equals("EVENT") || i.category().equals("MEETING")) tasks.add(new Task(i.category(), 0, i.title(), i.place(), i.date(), i.time(), "UPCOMING"));
        tasks.sort(Comparator.comparing(Task::date).thenComparing((x) -> x.time() == null ? "" : x.time()));
        List<Item> todayItems = upcoming.stream().filter((i) -> i.date().compareTo(t.toString()) <= 0 && i.endDate().compareTo(t.toString()) >= 0 && !i.category().equals("ASSIGNMENT") && !i.category().equals("HOMEWORK")).toList();
        return new Home(c, schoolName(), yearName(), t.toString(), school, today.size(), done, pending, tests, leaveNote, ap, p.min(), today, tasks.size() > 6 ? tasks.subList(0, 6) : tasks, todayItems, announcements(child, null, 3));
    }

    @Transactional(readOnly = true)
    public Alerts alerts(Long child) {
        Child c = pick(child);
        List<Object> a = annArgs(c);
        a.add(Date.valueOf(today().minusDays(30)));
        int ann = (int) count("select count(*) from school_announcements a left join stu_reads r on r.user_id = ? and r.source = 'A' and r.item_id = a.id where a.institution_id = ? and a.status = 'PUBLISHED' and a.publish_date <= ?"
                + " and ((a.teacher_id is null and a.audience in ('EVERYONE', ?)) or (a.teacher_id is not null and a.section_id = ? and a.target in ('BOTH', ?))) and r.item_id is null and a.publish_date >= ?", a.toArray());
        int msg = (int) count("select count(*) from tch_messages m left join stu_reads r on r.user_id = ? and r.source = 'M' and r.item_id = m.id where m.institution_id = ? and m.kind = 'PARENT' and m.direction = 'OUT' and m.student_id = ? and r.item_id is null", uid(), inst(), c.id());
        return new Alerts(ann, msg, ann + msg);
    }

    // ------------------------------------------------------------------ files

    @Transactional(readOnly = true)
    public Object[] file(Long child, Long id) {
        Child c = pick(child);
        List<Object[]> r = jdbc.query("select f.file_name, f.content_type, f.data from school_files f where f.id = ? and f.institution_id = ? and ("
                + " exists (select 1 from school_assignments a where a.file_id = f.id and a.section_id = ? and a.status = 'PUBLISHED')"
                + " or exists (select 1 from school_homework h where h.file_id = f.id and h.section_id = ? and h.status = 'PUBLISHED')"
                + " or exists (select 1 from school_announcements a where a.file_id = f.id and a.status = 'PUBLISHED' and a.publish_date <= ? and a.teacher_id is not null and a.section_id = ? and a.target in ('BOTH', ?))"
                + " or exists (select 1 from tch_messages m where m.file_id = f.id and m.student_id = ? and m.kind = 'PARENT' and m.direction = 'OUT'))",
                (rs, n) -> new Object[] { rs.getString(1), rs.getString(2), rs.getBytes(3) }, id, inst(), sec(c), sec(c), Date.valueOf(today()), sec(c), audienceFor(c), c.id());
        if (r.isEmpty()) throw ApiException.notFound("File");
        return r.get(0);
    }
}
