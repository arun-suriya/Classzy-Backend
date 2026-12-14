package com.centram.classzy.school.student;

import java.sql.Date;
import java.sql.Time;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import com.centram.classzy.common.ApiException;
import com.centram.classzy.common.CurrentUser;
import com.centram.classzy.common.WorkCalendar;
import com.centram.classzy.school.student.StuDto.Child;
import com.centram.classzy.school.student.StuDto.Period;
import com.centram.classzy.school.student.StuDto.ProgressPoint;
import com.centram.classzy.school.student.StuDto.Work;
import com.centram.classzy.school.student.StuTtDto.*;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Student / parent "Timetable" area: overview, subjects, full timetable, calendar, homework calendar and exam schedule.
 * Reads only what the school admin and teachers already publish (timetable, exams, homework, assignments, events, holidays, resources).
 */
@Service
@Transactional(readOnly = true)
public class StuTtService {
    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private static final DateTimeFormatter HM = DateTimeFormatter.ofPattern("HH:mm");

    private final JdbcTemplate jdbc;
    private final CurrentUser current;
    private final StuService stu;
    private Set<String> subjectCols;

    public StuTtService(JdbcTemplate jdbc, CurrentUser current, StuService stu) { this.jdbc = jdbc; this.current = current; this.stu = stu; }

    // ------------------------------------------------------------------ helpers

    private long inst() { return current.institutionId(); }
    private static LocalDate today() { return LocalDate.now(IST); }
    private static String hm(Time t) { return t == null ? null : t.toLocalTime().format(HM); }
    private static String day(Date d) { return d == null ? null : d.toLocalDate().toString(); }
    private long count(String sql, Object... a) { Long n = jdbc.queryForObject(sql, Long.class, a); return n == null ? 0 : n; }
    private static long sec(Child c) { return c.sectionId() == null ? 0 : c.sectionId(); }
    private static long cls(Child c) { return c.classId() == null ? 0 : c.classId(); }
    private static double round1(double v) { return Math.round(v * 10.0) / 10.0; }
    private static LocalDate parse(String s, LocalDate dflt) {
        if (s == null || s.isBlank()) return dflt;
        try { return LocalDate.parse(s.trim()); } catch (DateTimeParseException e) { throw ApiException.badRequest("Pick a valid date."); }
    }
    private static String dayName(int dow) { return DayOfWeek.of(dow).getDisplayName(TextStyle.FULL, Locale.ENGLISH); }

    /** subjects.code / subjects.category may or may not exist in this database, so the select adapts. */
    private synchronized Set<String> subjectCols() {
        if (subjectCols == null) subjectCols = new HashSet<>(jdbc.query("select column_name from information_schema.columns where table_name = 'subjects' and table_schema = current_schema()", (rs, n) -> rs.getString(1)));
        return subjectCols;
    }
    private String codeExpr() { return subjectCols().contains("code") ? "coalesce(su.code, '')" : "''"; }
    private String catExpr() { return subjectCols().contains("category") ? "upper(coalesce(su.category, 'CORE'))" : "'CORE'"; }

    private record Entry(int dow, long slotId, String slotName, LocalTime start, LocalTime end, String slotType, long subjectId, String subject, Long teacherId, String teacher, String room) {}

    /** Every published timetable row for the child's section (all days). */
    private List<Entry> entries(Child c) {
        return jdbc.query("select t.dow, sl.id, sl.name, sl.start_time, sl.end_time, sl.slot_type, su.id, su.name, te.id, te.full_name, s.room from timetable_entries t"
                + " join timetable_slots sl on sl.id = t.slot_id join subjects su on su.id = t.subject_id join sections s on s.id = t.section_id left join teachers te on te.id = t.teacher_id"
                + " join timetable_publish p on p.section_id = s.id and p.status = 'PUBLISHED' where t.institution_id = ? and t.section_id = ? and sl.active order by t.dow, sl.start_time",
                (rs, n) -> new Entry(rs.getInt(1), rs.getLong(2), rs.getString(3), rs.getTime(4).toLocalTime(), rs.getTime(5).toLocalTime(), rs.getString(6), rs.getLong(7), rs.getString(8), (Long) rs.getObject(9), rs.getString(10), rs.getString(11)), inst(), sec(c));
    }

    private record Cal(java.util.function.Predicate<LocalDate> wc, Map<LocalDate, String> holidays) {
        boolean works(LocalDate d) { return wc.test(d) && !holidays.containsKey(d); }
        String note(LocalDate d) { return holidays.containsKey(d) ? holidays.get(d) : wc.test(d) ? null : "No classes"; }
    }
    private Cal cal(LocalDate from, LocalDate to) {
        Map<LocalDate, String> h = new HashMap<>();
        jdbc.query("select name, start_date, end_date from timetable_holidays where institution_id = ? and active and start_date <= ? and end_date >= ?", (rs) -> {
            for (LocalDate d = rs.getDate(2).toLocalDate(); !d.isAfter(rs.getDate(3).toLocalDate()); d = d.plusDays(1)) if (!d.isBefore(from) && !d.isAfter(to)) h.put(d, rs.getString(1));
        }, inst(), Date.valueOf(to), Date.valueOf(from));
        var work = WorkCalendar.load(jdbc, inst());
        return new Cal((d) -> work.works(d), h);
    }

    private Info info(Child c) {
        Object[] s = jdbc.query("select coalesce(s.room, ''), (select t.full_name from teachers t where t.id = s.teacher_id) from sections s where s.id = ?", (rs, n) -> new Object[] { rs.getString(1), rs.getString(2) }, sec(c)).stream().findFirst().orElse(new Object[] { "", null });
        String term = jdbc.query("select name from terms where institution_id = ? and ? between start_date and end_date order by start_date limit 1", (rs, n) -> rs.getString(1), inst(), Date.valueOf(today())).stream().findFirst().orElse(null);
        return new Info(StuService.label(c), (String) s[1], (String) s[0], stu.yearName(), term, stu.schoolName());
    }

    // ------------------------------------------------------------------ subjects

    private List<Subj> subjects(Child c, List<Entry> all) {
        Cal cal = cal(today(), today().plusDays(14));
        List<Subj> out = new ArrayList<>(jdbc.query("select su.id, su.name, " + codeExpr() + ", " + catExpr() + " from class_subjects cs join subjects su on su.id = cs.subject_id where cs.class_id = ? order by su.name",
                (rs, n) -> {
                    long id = rs.getLong(1);
                    List<Entry> mine = all.stream().filter((e) -> e.subjectId() == id).toList();
                    String teachers = String.join(", ", mine.stream().map(Entry::teacher).filter((t) -> t != null).distinct().toList());
                    NextClass nx = nextOf(mine, cal);
                    return new Subj(id, rs.getString(2), rs.getString(3), rs.getString(4).contains("ELECTIVE") ? "Elective" : "Core", teachers, mine.size(), nx == null ? null : nx.date() + " " + nx.start());
                }, cls(c)));
        return out;
    }

    /** Next class (today if it has not ended yet, else the following days) among the given timetable rows. */
    private NextClass nextOf(List<Entry> rows, Cal cal) {
        LocalDateTimeHolder now = new LocalDateTimeHolder();
        for (int i = 0; i < 14; i++) {
            LocalDate d = now.date.plusDays(i);
            if (!cal.works(d)) continue;
            for (Entry e : rows) {
                if (e.dow() != d.getDayOfWeek().getValue() || "BREAK".equalsIgnoreCase(e.slotType())) continue;
                if (i == 0 && !e.end().isAfter(now.time)) continue;
                return new NextClass(e.subject(), d.toString(), e.start().format(HM), e.end().format(HM), e.room());
            }
        }
        return null;
    }
    private static final class LocalDateTimeHolder { final LocalDate date = today(); final LocalTime time = LocalTime.now(IST); }

    public List<Subj> subjects(Long child) { Child c = stu.pick(child); return subjects(c, entries(c)); }

    private Teacher teacherOf(Child c, long subjectId) {
        return jdbc.query("select te.id, te.full_name, u.email from timetable_entries t join teachers te on te.id = t.teacher_id left join users u on u.id = te.user_id where t.institution_id = ? and t.section_id = ? and t.subject_id = ? group by te.id, te.full_name, u.email order by count(*) desc limit 1",
                (rs, n) -> new Teacher(rs.getLong(1), rs.getString(2), rs.getString(3)), inst(), sec(c), subjectId).stream().findFirst().orElse(null);
    }

    private List<Res> resources(Child c, Long subjectId) {
        return jdbc.query("select r.id, r.title, r.resource_type, r.topic, r.link_url, r.file_id, f.file_name, r.teacher_name, r.created_at from tch_resources r left join school_files f on f.id = r.file_id"
                + " where r.institution_id = ? and r.visibility = 'SCHOOL' and r.section_id = ?" + (subjectId == null ? "" : " and r.subject_id = ?") + " order by r.created_at desc limit 50",
                (rs, n) -> new Res(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5), (Long) rs.getObject(6), rs.getString(7), rs.getString(8), rs.getTimestamp(9).toInstant().toString()),
                subjectId == null ? new Object[] { inst(), sec(c) } : new Object[] { inst(), sec(c), subjectId });
    }

    public Object[] resourceFile(Long child, Long id) {
        Child c = stu.pick(child);
        List<Object[]> r = jdbc.query("select f.file_name, f.content_type, f.data from tch_resources r join school_files f on f.id = r.file_id where r.id = ? and r.institution_id = ? and r.visibility = 'SCHOOL' and r.section_id = ?",
                (rs, n) -> new Object[] { rs.getString(1), rs.getString(2), rs.getBytes(3) }, id, inst(), sec(c));
        if (r.isEmpty()) throw ApiException.notFound("File");
        return r.get(0);
    }

    public SubjDetail subject(Long child, Long subjectId) {
        Child c = stu.pick(child);
        List<Entry> all = entries(c);
        Subj s = subjects(c, all).stream().filter((x) -> x.id() == subjectId).findFirst().orElseThrow(() -> ApiException.notFound("Subject"));
        List<Entry> mine = all.stream().filter((e) -> e.subjectId() == subjectId).toList();
        List<Sched> sched = mine.stream().map((e) -> new Sched(dayName(e.dow()), e.slotName(), e.start().format(HM), e.end().format(HM), e.room())).toList();
        List<Work> work = new ArrayList<>(stu.work(child, "ALL").items().stream().filter((w) -> w.subject().equals(s.name())).toList());
        int pending = (int) work.stream().filter((w) -> w.status().equals("PENDING") || w.status().equals("OVERDUE")).count();
        List<Exam> exams = exams(c, subjectId, null);
        int upcoming = (int) exams.stream().filter((e) -> !e.past()).count();
        List<ProgressPoint> prog = jdbc.query("select e.name, e.start_date, avg(mk.marks / p.max_marks * 100) from school_exam_marks mk join school_exam_results r on r.exam_id = mk.exam_id and r.subject_id = mk.subject_id and r.section_id = ? and r.status = 'APPROVED'"
                + " join school_exams e on e.id = mk.exam_id and e.institution_id = ? join school_exam_papers p on p.exam_id = mk.exam_id and p.subject_id = mk.subject_id and p.class_id = ? where mk.student_id = ? and mk.subject_id = ? and mk.marks is not null and p.max_marks > 0 group by e.id, e.name, e.start_date order by e.start_date",
                (rs, n) -> new ProgressPoint(rs.getString(1), day(rs.getDate(2)), round1(rs.getDouble(3))), sec(c), inst(), cls(c), c.id(), subjectId);
        Double avg = prog.isEmpty() ? null : round1(prog.stream().mapToDouble(ProgressPoint::percent).average().orElse(0));
        return new SubjDetail(s, info(c), teacherOf(c, subjectId), nextOf(mine, cal(today(), today().plusDays(14))), sched, pending, upcoming, avg, work, exams, prog, resources(c, subjectId));
    }

    // ------------------------------------------------------------------ exams

    private List<Exam> exams(Child c, Long subjectId, Long examId) {
        LocalDate t = today();
        List<Object> a = new ArrayList<>(List.of(sec(c), cls(c), inst()));
        String extra = "";
        if (subjectId != null) { extra += " and p.subject_id = ?"; a.add(subjectId); }
        if (examId != null) { extra += " and e.id = ?"; a.add(examId); }
        return jdbc.query("select e.id, su.id, e.name, su.name, e.exam_type, p.exam_date, p.start_time, p.end_time, p.max_marks from school_exams e join school_exam_sections es on es.exam_id = e.id and es.section_id = ?"
                + " join school_exam_papers p on p.exam_id = e.id and p.class_id = ? join subjects su on su.id = p.subject_id where e.institution_id = ? and e.status = 'PUBLISHED' and p.exam_date is not null" + extra + " order by p.exam_date, p.start_time limit 300",
                (rs, n) -> {
                    boolean past = rs.getDate(6).toLocalDate().isBefore(t);
                    return new Exam(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getString(4), rs.getString(5), day(rs.getDate(6)), hm(rs.getTime(7)), hm(rs.getTime(8)), (int) Math.round(rs.getDouble(9)), past, past ? "Completed" : "Scheduled");
                }, a.toArray());
    }

    public List<Exam> exams(Long child) { return exams(stu.pick(child), null, null); }

    public ExamDetail examDetail(Long child, Long examId, Long subjectId) {
        Child c = stu.pick(child);
        Exam e = exams(c, subjectId, examId).stream().findFirst().orElseThrow(() -> ApiException.notFound("Exam"));
        Info i = info(c);
        double hours = 0;
        if (e.start() != null && e.end() != null) hours = round1(Duration.between(LocalTime.parse(e.start()), LocalTime.parse(e.end())).toMinutes() / 60.0);
        List<Object[]> m = jdbc.query("select mk.marks, p.max_marks from school_exam_marks mk join school_exam_results r on r.exam_id = mk.exam_id and r.subject_id = mk.subject_id and r.section_id = ? and r.status = 'APPROVED'"
                + " join school_exam_papers p on p.exam_id = mk.exam_id and p.subject_id = mk.subject_id and p.class_id = ? where mk.exam_id = ? and mk.subject_id = ? and mk.student_id = ? and mk.marks is not null",
                (rs, n) -> new Object[] { rs.getDouble(1), rs.getDouble(2) }, sec(c), cls(c), examId, subjectId, c.id());
        Double marks = m.isEmpty() ? null : (Double) m.get(0)[0];
        Double pct = m.isEmpty() || (Double) m.get(0)[1] <= 0 ? null : round1((Double) m.get(0)[0] * 100 / (Double) m.get(0)[1]);
        String grade = null;
        if (pct != null) {
            try {
                grade = jdbc.query("select g.grade from grades g where g.grading_system_id = (select gs.id from grading_systems gs where gs.institution_id = ? and gs.active order by gs.id limit 1) and ? between g.marks_from and g.marks_to limit 1",
                        (rs, n) -> rs.getString(1), inst(), (int) Math.floor(pct + 0.5)).stream().findFirst().orElse(null);
            } catch (org.springframework.dao.DataAccessException ex) { grade = null; }
        }
        return new ExamDetail(e, i, i.room() == null || i.room().isBlank() ? null : i.room(), hours, teacherOf(c, subjectId), !m.isEmpty(), marks, pct, grade, resources(c, subjectId));
    }

    // ------------------------------------------------------------------ week / calendar / overview

    public Week week(Long child, String start) {
        Child c = stu.pick(child);
        LocalDate base = parse(start, today());
        LocalDate mon = base.minusDays(base.getDayOfWeek().getValue() - 1L), sat = mon.plusDays(5);
        List<Entry> all = entries(c);
        Cal cal = cal(mon, sat);
        List<Day> days = new ArrayList<>();
        for (int i = 0; i < 6; i++) { LocalDate d = mon.plusDays(i); days.add(new Day(d.toString(), i + 1, cal.works(d), cal.note(d))); }
        List<Slot> slots = jdbc.query("select id, name, start_time, end_time, slot_type from timetable_slots where institution_id = ? and active order by start_time, id",
                (rs, n) -> new Slot(rs.getLong(1), rs.getString(2), hm(rs.getTime(3)), hm(rs.getTime(4)), rs.getString(5)), inst());
        List<Cell> cells = all.stream().filter((e) -> !"BREAK".equalsIgnoreCase(e.slotType())).map((e) -> new Cell(e.dow(), e.slotId(), e.subjectId(), e.subject(), e.teacher(), e.room())).toList();
        List<CalItem> events = items(c, today(), today().plusDays(7), all, false).stream().filter((i) -> !i.kind().equals("CLASS")).limit(8).toList();
        return new Week(mon.toString(), sat.toString(), days, slots, cells, !all.isEmpty(), info(c), subjects(c, all), events);
    }

    /** Calendar entries between two dates. withClasses adds every period of every school day. */
    private List<CalItem> items(Child c, LocalDate from, LocalDate to, List<Entry> all, boolean withClasses) {
        List<CalItem> out = new ArrayList<>();
        Cal cal = cal(from, to);
        if (withClasses) {
            for (LocalDate d = from; !d.isAfter(to); d = d.plusDays(1)) {
                if (!cal.works(d)) continue;
                for (Entry e : all) if (e.dow() == d.getDayOfWeek().getValue() && !"BREAK".equalsIgnoreCase(e.slotType())) out.add(new CalItem("CLASS", e.subjectId(), e.subject(), d.toString(), d.toString(), e.start().format(HM), e.room(), e.subject()));
            }
        }
        out.addAll(jdbc.query("select id, title, event_date, coalesce(end_date, event_date), start_time, location from school_events where institution_id = ? and event_date <= ? and coalesce(end_date, event_date) >= ? and audience <> 'STAFF'",
                (rs, n) -> new CalItem("EVENT", rs.getLong(1), rs.getString(2), day(rs.getDate(3)), day(rs.getDate(4)), hm(rs.getTime(5)), rs.getString(6), null), inst(), Date.valueOf(to), Date.valueOf(from)));
        cal.holidays().forEach((d, name) -> out.add(new CalItem("HOLIDAY", 0, name, d.toString(), d.toString(), null, null, null)));
        out.addAll(jdbc.query("select e.id, su.name || ' – ' || e.name, p.exam_date, p.start_time, su.name from school_exams e join school_exam_sections es on es.exam_id = e.id and es.section_id = ? join school_exam_papers p on p.exam_id = e.id and p.class_id = ?"
                + " join subjects su on su.id = p.subject_id where e.institution_id = ? and e.status = 'PUBLISHED' and p.exam_date between ? and ?",
                (rs, n) -> new CalItem("EXAM", rs.getLong(1), rs.getString(2), day(rs.getDate(3)), day(rs.getDate(3)), hm(rs.getTime(4)), null, rs.getString(5)), sec(c), cls(c), inst(), Date.valueOf(from), Date.valueOf(to)));
        out.addAll(jdbc.query("select a.id, a.title, a.due_date, su.name from school_assignments a join subjects su on su.id = a.subject_id where a.institution_id = ? and a.section_id = ? and a.status = 'PUBLISHED' and a.due_date between ? and ?",
                (rs, n) -> new CalItem("ASSIGNMENT", rs.getLong(1), rs.getString(2), day(rs.getDate(3)), day(rs.getDate(3)), null, null, rs.getString(4)), inst(), sec(c), Date.valueOf(from), Date.valueOf(to)));
        out.addAll(jdbc.query("select h.id, h.title, h.due_date, su.name from school_homework h join subjects su on su.id = h.subject_id where h.institution_id = ? and h.section_id = ? and h.status = 'PUBLISHED' and h.due_date between ? and ?",
                (rs, n) -> new CalItem("HOMEWORK", rs.getLong(1), rs.getString(2), day(rs.getDate(3)), day(rs.getDate(3)), null, null, rs.getString(4)), inst(), sec(c), Date.valueOf(from), Date.valueOf(to)));
        out.addAll(jdbc.query("select m.id, 'Meeting with ' || coalesce(t.full_name, 'teacher'), m.meeting_date, m.start_time, m.place from tch_meetings m left join teachers t on t.id = m.teacher_id where m.institution_id = ? and m.student_id = ? and m.status = 'SCHEDULED' and m.meeting_date between ? and ?",
                (rs, n) -> new CalItem("MEETING", rs.getLong(1), rs.getString(2), day(rs.getDate(3)), day(rs.getDate(3)), hm(rs.getTime(4)), rs.getString(5), null), inst(), c.id(), Date.valueOf(from), Date.valueOf(to)));
        out.sort(Comparator.comparing(CalItem::date).thenComparing((i) -> i.time() == null ? "" : i.time()));
        return out;
    }

    public List<CalItem> calendar(Long child, String month) {
        Child c = stu.pick(child);
        YearMonth ym;
        try { ym = month == null || month.isBlank() ? YearMonth.from(today()) : YearMonth.parse(month.trim()); } catch (DateTimeParseException e) { throw ApiException.badRequest("Pick a valid month."); }
        return items(c, ym.atDay(1), ym.atEndOfMonth(), entries(c), true);
    }

    public Overview overview(Long child) {
        Child c = stu.pick(child);
        LocalDate t = today();
        List<Entry> all = entries(c);
        List<Subj> subj = subjects(c, all);
        long core = subj.stream().filter((s) -> s.type().equals("Core")).count();
        List<Entry> teach = all.stream().filter((e) -> !"BREAK".equalsIgnoreCase(e.slotType())).toList();
        Map<Integer, Long> perDay = new LinkedHashMap<>();
        teach.forEach((e) -> perDay.merge(e.dow(), 1L, Long::sum));
        int maxDay = (int) (long) perDay.values().stream().mapToLong((x) -> x).max().orElse(0);
        Cal cal = cal(t, t.plusDays(14));
        List<Period> today = stu.dayView(child, t.toString()).periods();
        int done = (int) today.stream().filter((p) -> p.status().equals("COMPLETED")).count();
        List<Work> work = stu.work(child, "PENDING").items();
        int hwPending = (int) work.stream().filter((w) -> w.kind().equals("HOMEWORK")).count();
        int dueTomorrow = (int) work.stream().filter((w) -> w.dueDate().equals(t.plusDays(1).toString())).count();
        List<Exam> exams = exams(c, null, null);
        List<Exam> up = exams.stream().filter((e) -> !e.past()).toList();
        List<Exam> past = new ArrayList<>(exams.stream().filter(Exam::past).toList());
        past.sort(Comparator.comparing(Exam::date).reversed());
        List<CalItem> events = items(c, t, t.plusDays(7), all, false).stream().filter((i) -> !i.kind().equals("HOLIDAY") || true).limit(8).toList();
        return new Overview(c, info(c), subj.size(), (int) core, subj.size() - (int) core, teach.size(), maxDay, hwPending, dueTomorrow, (int) exams.stream().filter((e) -> !e.past() && !LocalDate.parse(e.date()).isAfter(t.plusDays(30))).count(),
                up.isEmpty() ? null : up.get(0).date(), nextOf(teach, cal), done, today.size(), today, t.toString(), events, subj, up.size() > 8 ? up.subList(0, 8) : up, past.size() > 8 ? past.subList(0, 8) : past);
    }
}
