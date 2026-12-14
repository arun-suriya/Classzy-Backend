package com.centram.classzy.school.student;

import java.sql.Date;
import java.sql.Time;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.TextStyle;
import java.util.ArrayList;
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
import com.centram.classzy.school.student.StuAttDto.*;
import com.centram.classzy.school.student.StuDto.Child;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Student / parent Attendance area. Reads the same attendance marks the teacher and school admin write (school_att_marks),
 * the published timetable (for the per-period view) and the leave requests.
 */
@Service
@Transactional(readOnly = true)
public class StuAttService {
    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private static final DateTimeFormatter HM = DateTimeFormatter.ofPattern("HH:mm");

    private final JdbcTemplate jdbc;
    private final CurrentUser current;
    private final StuService stu;
    private Set<String> cols;

    public StuAttService(JdbcTemplate jdbc, CurrentUser current, StuService stu) { this.jdbc = jdbc; this.current = current; this.stu = stu; }

    private long inst() { return current.institutionId(); }
    private static LocalDate today() { return LocalDate.now(IST); }
    private static double round1(double v) { return Math.round(v * 10.0) / 10.0; }
    private static String day(Date d) { return d == null ? null : d.toLocalDate().toString(); }
    private static String hm(Time t) { return t == null ? null : t.toLocalTime().format(HM); }
    private static String dow(LocalDate d) { return d.getDayOfWeek().getDisplayName(TextStyle.SHORT, Locale.ENGLISH); }
    private long count(String sql, Object... a) { Long n = jdbc.queryForObject(sql, Long.class, a); return n == null ? 0 : n; }

    /** Optional columns of school_att_marks (in/out time, marked by/on) differ between schools' schemas, so they are detected. */
    private synchronized Set<String> cols() {
        if (cols == null) cols = new HashSet<>(jdbc.query("select column_name from information_schema.columns where table_name = 'school_att_marks' and table_schema = current_schema()", (rs, n) -> rs.getString(1)));
        return cols;
    }
    private String pickCol(String... names) { for (String n : names) if (cols().contains(n)) return n; return null; }
    private String sel(String col) { return col == null ? "null" : col; }

    private static String time(Object o) {
        if (o == null) return null;
        if (o instanceof Time t) return t.toLocalTime().format(HM);
        if (o instanceof Timestamp t) return t.toInstant().atZone(IST).toLocalTime().format(HM);
        if (o instanceof java.time.OffsetDateTime t) return t.atZoneSameInstant(IST).toLocalTime().format(HM);
        String s = o.toString();
        return s.length() >= 5 && s.charAt(2) == ':' ? s.substring(0, 5) : null;
    }
    private static String stamp(Object o) {
        if (o instanceof Timestamp t) return t.toInstant().atZone(IST).format(DateTimeFormatter.ofPattern("dd MMM yyyy, hh:mm a", Locale.ENGLISH));
        if (o instanceof java.time.OffsetDateTime t) return t.atZoneSameInstant(IST).format(DateTimeFormatter.ofPattern("dd MMM yyyy, hh:mm a", Locale.ENGLISH));
        return null;
    }
    private static String dur(String in, String out) {
        if (in == null || out == null) return null;
        long m = Duration.between(LocalTime.parse(in), LocalTime.parse(out)).toMinutes();
        return m <= 0 ? null : (m / 60) + "h " + String.format("%02d", m % 60) + "m";
    }
    private static String norm(String s) { return s == null ? "" : s.trim().toUpperCase().replace(' ', '_').replace('-', '_'); }

    private record Policy(int min, boolean late, boolean leave) {}
    private Policy policy() {
        return jdbc.query("select min_attendance_pct, count_late, count_on_leave from attendance_settings where institution_id = ?", (rs, n) -> new Policy(rs.getInt(1), rs.getBoolean(2), rs.getBoolean(3)), inst()).stream().findFirst().orElse(new Policy(75, true, true));
    }
    private LocalDate yearStart() {
        return jdbc.query("select start_date from academic_years where institution_id = ? and active order by is_current desc, start_date desc limit 1", (rs, n) -> rs.getDate(1).toLocalDate(), inst()).stream().findFirst().orElse(LocalDate.of(today().getMonthValue() >= 4 ? today().getYear() : today().getYear() - 1, 4, 1));
    }
    private List<TermOpt> terms() {
        return jdbc.query("select id, name, start_date, end_date from terms where institution_id = ? and active order by start_date", (rs, n) -> new TermOpt(rs.getLong(1), rs.getString(2), day(rs.getDate(3)), day(rs.getDate(4))), inst());
    }
    private LocalDate[] range(Long termId, List<TermOpt> terms) {
        LocalDate from = yearStart(), to = today();
        if (termId != null) {
            TermOpt t = terms.stream().filter((x) -> x.id() == termId).findFirst().orElseThrow(() -> ApiException.notFound("Term"));
            from = LocalDate.parse(t.start());
            LocalDate end = LocalDate.parse(t.end());
            if (end.isBefore(to)) to = end;
        }
        return new LocalDate[] { from, to };
    }

    private Counts counts(long studentId, LocalDate from, LocalDate to) {
        int[] r = new int[5];
        jdbc.query("select status, count(*) from school_att_marks where student_id = ? and att_date between ? and ? group by status", (rs) -> {
            String s = norm(rs.getString(1));
            if (s.equals("PRESENT")) r[0] += rs.getInt(2); else if (s.equals("ABSENT")) r[1] += rs.getInt(2); else if (s.equals("LATE")) r[2] += rs.getInt(2); else if (s.startsWith("HALF")) r[3] += rs.getInt(2); else if (s.equals("ON_LEAVE")) r[4] += rs.getInt(2);
        }, studentId, Date.valueOf(from), Date.valueOf(to));
        return build(r, policy());
    }
    private static Counts build(int[] r, Policy p) {
        int total = r[0] + r[1] + r[2] + r[3] + r[4];
        Double pct = total == 0 ? null : round1((r[0] + (p.late() ? r[2] : 0) + (p.leave() ? r[4] : 0) + r[3] * 0.5) * 100.0 / total);
        return new Counts(r[0], r[1], r[2], r[3], r[4], total, pct);
    }

    private List<Row> rows(long studentId, LocalDate from, LocalDate to, String status, boolean desc, int limit, int offset) {
        String inC = pickCol("in_time", "check_in", "check_in_time", "arrival_time"), outC = pickCol("out_time", "check_out", "check_out_time", "departure_time");
        String sql = "select att_date, status, remarks, " + sel(inC) + ", " + sel(outC) + " from school_att_marks where student_id = ? and att_date between ? and ?"
                + (status == null ? "" : " and upper(replace(status, ' ', '_')) like ?") + " order by att_date " + (desc ? "desc" : "asc") + " limit ? offset ?";
        List<Object> a = new ArrayList<>(List.of(studentId, Date.valueOf(from), Date.valueOf(to)));
        if (status != null) a.add(status.equals("HALF_DAY") ? "HALF%" : status);
        a.add(limit); a.add(offset);
        return jdbc.query(sql, (rs, n) -> {
            LocalDate d = rs.getDate(1).toLocalDate();
            String in = time(rs.getObject(4)), out = time(rs.getObject(5));
            String st = norm(rs.getString(2));
            return new Row(d.toString(), dow(d), st.startsWith("HALF") ? "HALF_DAY" : st, in, out, dur(in, out), rs.getString(3));
        }, a.toArray());
    }

    private static String statusParam(String s) {
        if (s == null || s.isBlank() || s.equalsIgnoreCase("ALL")) return null;
        String n = norm(s);
        if (!Set.of("PRESENT", "ABSENT", "LATE", "HALF_DAY", "ON_LEAVE").contains(n)) throw ApiException.badRequest("Unknown status filter.");
        return n;
    }
    private static LocalDate date(String s, LocalDate dflt) {
        if (s == null || s.isBlank()) return dflt;
        try { return LocalDate.parse(s.trim()); } catch (DateTimeParseException e) { throw ApiException.badRequest("Pick a valid date."); }
    }
    private static YearMonth ym(String s) {
        try { return s == null || s.isBlank() ? YearMonth.from(today()) : YearMonth.parse(s.trim()); } catch (DateTimeParseException e) { throw ApiException.badRequest("Pick a valid month."); }
    }

    // ------------------------------------------------------------------ overview / daily list

    public Overview overview(Long child, Long termId, String month) {
        Child c = stu.pick(child);
        List<TermOpt> terms = terms();
        LocalDate[] r = range(termId, terms);
        YearMonth m = ym(month);
        Counts total = counts(c.id(), r[0], r[1]);
        Policy p = policy();
        return new Overview(c, stu.yearName(), termId, r[0].toString(), r[1].toString(), terms, total, p.min(), total.pct() != null && total.pct() < p.min(), m.toString(), counts(c.id(), m.atDay(1), m.atEndOfMonth()),
                rows(c.id(), r[0], today(), null, true, 7, 0));
    }

    public Page daily(Long child, Long termId, String from, String to, String status, int page, int size) {
        Child c = stu.pick(child);
        LocalDate[] r = range(termId, terms());
        LocalDate f = date(from, r[0]), t = date(to, r[1]);
        if (t.isBefore(f)) throw ApiException.badRequest("The end date is before the start date.");
        String st = statusParam(status);
        int sz = Math.max(5, Math.min(size, 50)), pg = Math.max(page, 1);
        long total = count("select count(*) from school_att_marks where student_id = ? and att_date between ? and ?" + (st == null ? "" : " and upper(replace(status, ' ', '_')) like ?"),
                st == null ? new Object[] { c.id(), Date.valueOf(f), Date.valueOf(t) } : new Object[] { c.id(), Date.valueOf(f), Date.valueOf(t), st.equals("HALF_DAY") ? "HALF%" : st });
        return new Page(rows(c.id(), f, t, st, true, sz, (pg - 1) * sz), (int) total, pg, sz);
    }

    // ------------------------------------------------------------------ one day, period by period

    private record Wc(java.util.function.Predicate<LocalDate> works) {}
    private Wc wc() { var w = WorkCalendar.load(jdbc, inst()); return new Wc((d) -> w.works(d)); }
    private String holiday(LocalDate d) {
        return jdbc.query("select name from timetable_holidays where institution_id = ? and active and ? between start_date and end_date limit 1", (rs, n) -> rs.getString(1), inst(), Date.valueOf(d)).stream().findFirst().orElse(null);
    }

    public Day day(Long child, String dateStr) {
        Child c = stu.pick(child);
        LocalDate d = date(dateStr, today());
        String hol = holiday(d);
        boolean working = hol == null && wc().works().test(d);
        String note = hol != null ? hol : working ? null : "No classes";
        String inC = pickCol("in_time", "check_in", "check_in_time", "arrival_time"), outC = pickCol("out_time", "check_out", "check_out_time", "departure_time");
        String byC = pickCol("marked_by", "updated_by", "created_by"), onC = pickCol("updated_at", "marked_at", "created_at");
        Object[] m = jdbc.query("select status, remarks, " + sel(inC) + ", " + sel(outC) + ", " + sel(byC) + ", " + sel(onC) + " from school_att_marks where student_id = ? and att_date = ?",
                (rs, n) -> new Object[] { rs.getString(1), rs.getString(2), rs.getObject(3), rs.getObject(4), rs.getObject(5), rs.getObject(6) }, c.id(), Date.valueOf(d)).stream().findFirst().orElse(null);
        String status = m == null ? (working && !d.isAfter(today()) ? "NOT_MARKED" : null) : norm((String) m[0]);
        if (status != null && status.startsWith("HALF")) status = "HALF_DAY";
        String in = m == null ? null : time(m[2]), out = m == null ? null : time(m[3]);
        String by = m == null || m[4] == null ? null : m[4].toString().matches("\\d+") ? "Teacher" : m[4].toString();
        List<PeriodRow> periods = new ArrayList<>();
        if (working) {
            final String st = status;
            int[] no = { 0 };
            jdbc.query("select sl.name, sl.start_time, sl.end_time, su.name, te.full_name, s.room from timetable_entries t join timetable_slots sl on sl.id = t.slot_id join subjects su on su.id = t.subject_id join sections s on s.id = t.section_id"
                    + " left join teachers te on te.id = t.teacher_id join timetable_publish p on p.section_id = s.id and p.status = 'PUBLISHED' where t.institution_id = ? and t.section_id = ? and t.dow = ? and sl.active and upper(coalesce(sl.slot_type, '')) <> 'BREAK' order by sl.start_time",
                    (rs) -> { periods.add(new PeriodRow(++no[0], rs.getString(1), hm(rs.getTime(2)), hm(rs.getTime(3)), rs.getString(4), rs.getString(5), rs.getString(6), st)); },
                    inst(), c.sectionId() == null ? 0L : c.sectionId(), d.getDayOfWeek().getValue());
        }
        String term = terms().stream().filter((t) -> !d.isBefore(LocalDate.parse(t.start())) && !d.isAfter(LocalDate.parse(t.end()))).map(TermOpt::name).findFirst().orElse(null);
        return new Day(d.toString(), d.getDayOfWeek().getDisplayName(TextStyle.FULL, Locale.ENGLISH), working, note, status, m == null ? null : (String) m[1], in, out, dur(in, out), by, m == null ? null : stamp(m[5]),
                stu.yearName(), term, StuService.label(c), periods);
    }

    // ------------------------------------------------------------------ month

    public Month month(Long child, String month) {
        Child c = stu.pick(child);
        YearMonth m = ym(month);
        LocalDate first = m.atDay(1), last = m.atEndOfMonth();
        List<Row> rows = rows(c.id(), first, last, null, false, 400, 0);
        Counts counts = counts(c.id(), first, last);
        var cal = wc();
        List<String> off = new ArrayList<>();
        Map<LocalDate, Boolean> workMap = new LinkedHashMap<>();
        jdbc.query("select start_date, end_date from timetable_holidays where institution_id = ? and active and start_date <= ? and end_date >= ?", (rs) -> {
            for (LocalDate d = rs.getDate(1).toLocalDate(); !d.isAfter(rs.getDate(2).toLocalDate()); d = d.plusDays(1)) workMap.put(d, false);
        }, inst(), Date.valueOf(last), Date.valueOf(first));
        int working = 0;
        for (LocalDate d = first; !d.isAfter(last); d = d.plusDays(1)) {
            boolean w = workMap.getOrDefault(d, true) && cal.works().test(d);
            if (w) working++; else off.add(d.toString());
        }
        // subject-wise: every timetable period of every marked day counts as held; attended unless the day was absent / on leave
        Map<String, int[]> subj = new LinkedHashMap<>();
        Map<Integer, List<String>> byDow = new HashMap<>();
        jdbc.query("select t.dow, su.name from timetable_entries t join timetable_slots sl on sl.id = t.slot_id join subjects su on su.id = t.subject_id join timetable_publish p on p.section_id = t.section_id and p.status = 'PUBLISHED' where t.institution_id = ? and t.section_id = ? and sl.active and upper(coalesce(sl.slot_type, '')) <> 'BREAK'",
                (rs) -> { byDow.computeIfAbsent(rs.getInt(1), (k) -> new ArrayList<>()).add(rs.getString(2)); }, inst(), c.sectionId() == null ? 0L : c.sectionId());
        List<Note> notes = new ArrayList<>();
        for (Row r : rows) {
            LocalDate d = LocalDate.parse(r.date());
            boolean away = r.status().equals("ABSENT") || r.status().equals("ON_LEAVE");
            for (String s : byDow.getOrDefault(d.getDayOfWeek().getValue(), List.of())) {
                int[] v = subj.computeIfAbsent(s, (k) -> new int[2]);
                v[0]++;
                if (!away) v[1]++;
            }
            if (r.remarks() != null && !r.remarks().isBlank() || r.status().equals("ABSENT") || r.status().equals("LATE")) notes.add(new Note(r.date(), r.status(), r.remarks() == null || r.remarks().isBlank() ? "No reason recorded" : r.remarks()));
        }
        List<SubjAtt> subjects = new ArrayList<>();
        subj.forEach((k, v) -> subjects.add(new SubjAtt(k, v[0], v[1], v[0] - v[1], v[0] == 0 ? null : round1(v[1] * 100.0 / v[0]))));
        return new Month(m.toString(), c.name(), StuService.label(c), c.admissionNo(), counts, working, rows, off, subjects, notes);
    }

    // ------------------------------------------------------------------ report

    public Report report(Long child, Long termId) {
        Child c = stu.pick(child);
        List<TermOpt> terms = terms();
        LocalDate[] r = range(termId, terms);
        var cal = wc();
        Policy p = policy();
        List<MonthLine> lines = new ArrayList<>();
        for (YearMonth m = YearMonth.from(r[0]); !m.isAfter(YearMonth.from(r[1])); m = m.plusMonths(1)) {
            LocalDate f = m.atDay(1).isBefore(r[0]) ? r[0] : m.atDay(1), t = m.atEndOfMonth().isAfter(r[1]) ? r[1] : m.atEndOfMonth();
            Counts k = counts(c.id(), f, t);
            Set<LocalDate> hol = new HashSet<>();
            jdbc.query("select start_date, end_date from timetable_holidays where institution_id = ? and active and start_date <= ? and end_date >= ?", (rs) -> {
                for (LocalDate d = rs.getDate(1).toLocalDate(); !d.isAfter(rs.getDate(2).toLocalDate()); d = d.plusDays(1)) hol.add(d);
            }, inst(), Date.valueOf(t), Date.valueOf(f));
            int w = 0;
            for (LocalDate d = f; !d.isAfter(t); d = d.plusDays(1)) if (!hol.contains(d) && cal.works().test(d)) w++;
            lines.add(new MonthLine(m.toString(), m.getMonth().getDisplayName(TextStyle.FULL, Locale.ENGLISH) + " " + m.getYear(), w, k.present(), k.absent(), k.late(), k.halfDay(), k.onLeave(), k.pct()));
        }
        return new Report(stu.yearName(), termId, terms, lines, counts(c.id(), r[0], r[1]));
    }

    /** CSV for MONTH (month=yyyy-MM), TERM (the chosen term or the term containing today) or YEAR. Returns {filename, csv}. */
    public String[] csv(Long child, String kind, String month, Long termId) {
        Child c = stu.pick(child);
        String k = kind == null ? "MONTH" : kind.trim().toUpperCase();
        StringBuilder b = new StringBuilder("﻿");
        b.append("Student,").append(esc(c.name())).append("\nClass,").append(esc(StuService.label(c))).append("\n\n");
        if (k.equals("MONTH")) {
            Month m = month(child, month);
            b.append("Date,Day,Status,In Time,Out Time,Remarks\n");
            for (Row r : m.rows()) b.append(r.date()).append(',').append(r.day()).append(',').append(r.status()).append(',').append(r.in() == null ? "" : r.in()).append(',').append(r.out() == null ? "" : r.out()).append(',').append(esc(r.remarks())).append('\n');
            b.append("\nPresent,").append(m.counts().present()).append("\nAbsent,").append(m.counts().absent()).append("\nLate,").append(m.counts().late()).append("\nHalf Day,").append(m.counts().halfDay()).append("\nOn Leave,").append(m.counts().onLeave()).append("\nWorking Days,").append(m.workingDays()).append('\n');
            return new String[] { "attendance-" + m.month() + ".csv", b.toString() };
        }
        Long tid = termId;
        if (k.equals("TERM") && tid == null) {
            LocalDate t = today();
            tid = terms().stream().filter((x) -> !t.isBefore(LocalDate.parse(x.start())) && !t.isAfter(LocalDate.parse(x.end()))).map(TermOpt::id).findFirst().orElse(null);
        }
        Report r = report(child, k.equals("YEAR") ? null : tid);
        b.append("Month,Working Days,Present,Absent,Late,Half Day,On Leave,Attendance %\n");
        for (MonthLine l : r.months()) b.append(esc(l.label())).append(',').append(l.workingDays()).append(',').append(l.present()).append(',').append(l.absent()).append(',').append(l.late()).append(',').append(l.halfDay()).append(',').append(l.onLeave()).append(',').append(l.pct() == null ? "" : l.pct()).append('\n');
        return new String[] { "attendance-" + (k.equals("YEAR") ? "year" : "term") + ".csv", b.toString() };
    }
    private static String esc(String s) { return s == null ? "" : "\"" + s.replace("\"", "\"\"") + "\""; }
}
