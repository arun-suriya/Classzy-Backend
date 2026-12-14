package com.centram.classzy.school.teacher;

import java.sql.Date;
import java.sql.Time;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.centram.classzy.audit.AuditService;
import com.centram.classzy.common.ApiException;
import com.centram.classzy.common.CurrentUser;
import com.centram.classzy.common.FieldErrorsException;
import com.centram.classzy.school.academics.AcaDto.AsgBody;
import com.centram.classzy.school.academics.AcaDto.AsgRow;
import com.centram.classzy.school.academics.AcaDto.HwBody;
import com.centram.classzy.school.academics.AcaDto.HwRow;
import com.centram.classzy.school.academics.AcaDto.SubBody;
import com.centram.classzy.school.academics.AcaDto.Submission;
import com.centram.classzy.school.academics.WorkService;
import com.centram.classzy.school.attend.AttnDto;
import com.centram.classzy.school.attend.AttnService;
import com.centram.classzy.school.comm.MsgDto;
import com.centram.classzy.school.comm.MsgService;
import com.centram.classzy.school.exams.ExamDto;
import com.centram.classzy.school.exams.SchoolResultService;
import com.centram.classzy.school.teacher.TchDto.*;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Everything a logged-in teacher can see or do. The login is matched to a staff record by e-mail; from there every
 * read and write is limited to the sections the teacher is class teacher of or is timetabled to teach.
 * Marking, marks entry, homework and messaging reuse the admin services, so the rules are identical.
 */
@Service
@Transactional
public class TchService {

    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private static final DateTimeFormatter HM = DateTimeFormatter.ofPattern("HH:mm");
    /** The school's working year: the one flagged current, otherwise the latest active year (the same default the school admin screens open on). */
    private static final String YEAR = " c.academic_year_id = (select y.id from academic_years y where y.institution_id = ? and y.active order by y.is_current desc, y.start_date desc limit 1)";

    private final JdbcTemplate jdbc;
    private final CurrentUser current;
    private final AuditService audit;
    private final AttnService attendance;
    private final WorkService work;
    private final SchoolResultService results;
    private final MsgService messages;

    public TchService(JdbcTemplate jdbc, CurrentUser current, AuditService audit, AttnService attendance, WorkService work, SchoolResultService results, MsgService messages) {
        this.jdbc = jdbc; this.current = current; this.audit = audit; this.attendance = attendance; this.work = work; this.results = results; this.messages = messages;
    }

    private long inst() { return current.institutionId(); }
    private String actor() { return current.principal().email(); }
    private static LocalDate today() { return LocalDate.now(IST); }
    private static String hm(Time t) { return t == null ? null : t.toLocalTime().format(HM); }
    private static String day(Date d) { return d == null ? null : d.toLocalDate().toString(); }
    private static String clip(String s, int max) { if (s == null) return null; String t = s.trim(); return t.isEmpty() ? null : (t.length() > max ? t.substring(0, max) : t); }
    private long count(String sql, Object... a) { Long n = jdbc.queryForObject(sql, Long.class, a); return n == null ? 0 : n; }

    // ------------------------------------------------------------------ who am I

    private record Me(long id, String name) {}

    private Me meOrNull() {
        return jdbc.query("select id, full_name from teachers where institution_id = ? and active and (user_id = ? or lower(email) = lower(?)) order by case when user_id = ? then 0 else 1 end, id limit 1",
                (rs, n) -> new Me(rs.getLong(1), rs.getString(2)), inst(), current.principal().userId(), actor(), current.principal().userId())
                .stream().findFirst().orElse(null);
    }

    /**
     * Finds the staff record for the signed-in teacher, linking one when there isn't a match yet: a staff member with the same
     * name and no e-mail gets this login's e-mail; otherwise a new staff record is created from the login. Writes, so it is
     * only called from the non-read-only entry points (options, home, profile).
     */
    private Me linkOrNull() {
        Me m = meOrNull();
        if (m != null) {
            jdbc.update("update teachers set user_id = ? where id = ? and user_id is null and not exists (select 1 from teachers x where x.user_id = ?)", current.principal().userId(), m.id(), current.principal().userId());
            return m;
        }
        String full = jdbc.query("select full_name from users where id = ?", (rs, n) -> rs.getString(1), current.principal().userId()).stream().findFirst().orElse(null);
        String name = full == null || full.isBlank() ? actor() : full.trim();
        List<Long> same = jdbc.query("select id from teachers where institution_id = ? and active and lower(full_name) = lower(?) and (email is null or trim(email) = '')", (rs, n) -> rs.getLong(1), inst(), name);
        if (same.size() == 1) {
            jdbc.update("update teachers set email = ?, user_id = coalesce(user_id, ?) where id = ?", actor(), current.principal().userId(), same.get(0));
            audit.record("TEACHER_LINKED", "TEACHER", same.get(0), inst(), "Staff record linked to login " + actor());
            return meOrNull();
        }
        long next = count("select count(*) from teachers where institution_id = ?", inst()) + 1;
        String code;
        do { code = "STF-" + String.format("%04d", next++); } while (count("select count(*) from teachers where institution_id = ? and lower(staff_code) = lower(?)", inst(), code) > 0);
        Long id = jdbc.queryForObject("insert into teachers (institution_id, full_name, email, staff_code, staff_type, designation, joining_date, user_id) values (?,?,?,?, 'TEACHING', 'Teacher', ?, ?) returning id", Long.class, inst(), name, actor(), code, Date.valueOf(today()), current.principal().userId());
        audit.record("TEACHER_LINKED", "TEACHER", id, inst(), "Staff record created for login " + actor());
        return meOrNull();
    }

    private Me me() {
        Me m = meOrNull();
        if (m == null) throw ApiException.conflict("Your login isn't linked to a staff record yet. Ask your school admin to add your login e-mail to your staff profile.");
        return m;
    }

    private List<SecOpt> sections(Me me) {
        return jdbc.query("select s.id, c.id, c.name || ' – ' || s.name, coalesce(s.teacher_id = ?, false) from sections s join school_classes c on c.id = s.school_class_id"
                + " where s.institution_id = ? and s.active and c.active and" + YEAR
                + " and (s.teacher_id = ? or exists (select 1 from timetable_entries t where t.section_id = s.id and t.teacher_id = ?))"
                + " order by coalesce(c.grade_level, -1), c.name, s.name",
                (rs, n) -> new SecOpt(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getBoolean(4)), me.id(), inst(), inst(), me.id(), me.id());
    }

    private List<PairOpt> pairs(Me me) {
        return jdbc.query("select distinct t.section_id, t.subject_id, c.name || ' – ' || s.name, su.name, coalesce(c.grade_level, -1), c.name, s.name from timetable_entries t"
                + " join sections s on s.id = t.section_id join school_classes c on c.id = s.school_class_id join subjects su on su.id = t.subject_id"
                + " where t.teacher_id = ? and t.institution_id = ? and s.active and c.active and" + YEAR + " order by 5, 6, 7, 4",
                (rs, n) -> new PairOpt(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getString(4)), me.id(), inst(), inst());
    }

    private SecOpt section(Me me, Long sectionId) {
        if (sectionId == null) throw ApiException.badRequest("Choose a class.");
        return sections(me).stream().filter((s) -> s.sectionId() == sectionId).findFirst().orElseThrow(() -> ApiException.conflict("That class isn't assigned to you."));
    }

    private SecOpt classTeacherSection(Me me, Long sectionId) {
        SecOpt s = section(me, sectionId);
        if (!s.classTeacher()) throw ApiException.conflict("Only the class teacher of " + s.label() + " can mark its daily attendance.");
        return s;
    }

    // ---- small hooks for TchTestService / TchBankService (they live in their own classes to keep this one readable)
    public long teacherId() { return me().id(); }
    public String teacherName() { return me().name(); }
    public void requirePair(Long sectionId, Long subjectId) { pair(me(), sectionId, subjectId); }
    public void requireOwnItem(String table, Long id) { ownItem(me(), table, id); }
    public List<PairOpt> myPairs() { return pairs(me()); }
    public SecOpt requireSection(Long sectionId) { return section(me(), sectionId); }
    public List<SecOpt> mySections() { return sections(me()); }
    public Me2 meInfo() { Me m = me(); return new Me2(m.id(), m.name()); }
    public record Me2(long id, String name) {}
    public Progress progressFor(Long sectionId, Long subjectId, Long termId) { return progress(sectionId, subjectId, termId); }
    public LocalDate[] termDates(Long termId) { me(); return termRange(termId); }
    public int minAttendance() { me(); return policy().min(); }
    public String gradeOf(Double pct) { me(); return gradeIn(gradeScale(), pct); }
    public Map<Long, double[]> attendanceIn(Long sectionId, LocalDate from, LocalDate to) { me(); return attendanceRates(sectionId, from, to); }

    private PairOpt pair(Me me, Long sectionId, Long subjectId) {
        if (sectionId == null || subjectId == null) throw ApiException.badRequest("Choose a class and a subject.");
        return pairs(me).stream().filter((p) -> p.sectionId() == sectionId && p.subjectId() == subjectId).findFirst()
                .orElseThrow(() -> ApiException.conflict("You aren't timetabled to teach that subject in that class."));
    }

    private record Policy(int min, boolean late, boolean leave) {}
    private Policy policy() {
        List<Policy> p = jdbc.query("select min_attendance_pct, count_late, count_on_leave from attendance_settings where institution_id = ?", (rs, i) -> new Policy(rs.getInt(1), rs.getBoolean(2), rs.getBoolean(3)), inst());
        return p.isEmpty() ? new Policy(75, true, false) : p.get(0);
    }

    public Options options() {
        Me m = linkOrNull();
        String school = jdbc.query("select name from institutions where id = ?", (rs, n) -> rs.getString(1), inst()).stream().findFirst().orElse(null);
        String year = jdbc.query("select name from academic_years where institution_id = ? and active order by is_current desc, start_date desc limit 1", (rs, n) -> rs.getString(1), inst()).stream().findFirst().orElse(null);
        if (m == null) return new Options(today().toString(), false, List.of(), List.of(), policy().min(), school, null, year);
        String desig = jdbc.query("select designation from teachers where id = ?", (rs, n) -> rs.getString(1), m.id()).stream().findFirst().orElse(null);
        return new Options(today().toString(), true, sections(m), pairs(m), policy().min(), school, desig, year);
    }

    // ------------------------------------------------------------------ profile

    static final List<String> LANGS = List.of("English", "Hindi", "Tamil");
    static final List<String> ZONES = List.of("Asia/Kolkata", "Asia/Dubai", "Asia/Singapore", "Europe/London", "America/New_York");
    static final List<String> DATE_FORMATS = List.of("DD MMM YYYY", "DD/MM/YYYY", "MM/DD/YYYY", "YYYY-MM-DD");

    public Profile profile() {
        Me m = linkOrNull();
        if (m == null) return new Profile(false, null, null, null, actor(), null, null, null, null, null, List.of(), List.of(), 0, List.of(), null, null, null, List.of(), List.of(), defaultNotif(), defaultPrefs(), List.of());
        Object[] r = jdbc.query("select t.staff_code, t.email, t.phone, t.designation, d.name, t.joining_date, t.about from teachers t left join school_departments d on d.id = t.department_id where t.id = ?",
                (rs, n) -> new Object[] { rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5), day(rs.getDate(6)), rs.getString(7) }, m.id()).get(0);
        List<PairOpt> ps = pairs(m);
        List<SecOpt> secOpts = sections(m);
        Set<String> subjects = new LinkedHashSet<>();
        Set<Long> secs = new LinkedHashSet<>();
        for (PairOpt p : ps) { subjects.add(p.subject()); secs.add(p.sectionId()); }
        List<String> ct = new ArrayList<>();
        List<String> classes = new ArrayList<>();
        List<AssignRow> rows = new ArrayList<>();
        Set<Long> withSubject = new HashSet<>();
        for (SecOpt s : secOpts) {
            classes.add(s.label());
            if (s.classTeacher()) ct.add(s.label());
            for (PairOpt p : ps) if (p.sectionId() == s.sectionId()) { rows.add(new AssignRow(p.subject(), s.label(), s.classTeacher() ? "Class Teacher" : "Subject Teacher")); withSubject.add(s.sectionId()); }
            if (s.classTeacher() && !withSubject.contains(s.sectionId())) rows.add(new AssignRow("—", s.label(), "Class Teacher"));
        }
        String name = m.name() == null ? "" : m.name().trim();
        int sp = name.lastIndexOf(' ');
        String first = sp < 0 ? name : name.substring(0, sp), last = sp < 0 ? "" : name.substring(sp + 1);
        String year = jdbc.query("select name from academic_years where institution_id = ? and active order by is_current desc, start_date desc limit 1", (rs, n) -> rs.getString(1), inst()).stream().findFirst().orElse(null);
        return new Profile(true, m.id(), m.name(), (String) r[0], (String) r[1], (String) r[2], (String) r[3], (String) r[4], (String) r[5], (String) r[6], new ArrayList<>(subjects), ct, secs.size(), quals(m),
                first, last, year, classes, rows, notif(m), prefs(m), secOpts);
    }

    private static Notif defaultNotif() { return new Notif(true, true, true, true, true, true); }
    private static Prefs defaultPrefs() { return new Prefs("English", "Asia/Kolkata", "DD MMM YYYY", null); }

    private Notif notif(Me m) {
        List<Notif> l = jdbc.query("select n_assign_email, n_assign_app, n_parent_email, n_parent_app, n_announce_email, n_announce_app from school_teacher_prefs where teacher_id = ?",
                (rs, n) -> new Notif(rs.getBoolean(1), rs.getBoolean(2), rs.getBoolean(3), rs.getBoolean(4), rs.getBoolean(5), rs.getBoolean(6)), m.id());
        return l.isEmpty() ? defaultNotif() : l.get(0);
    }

    private Prefs prefs(Me m) {
        List<Prefs> l = jdbc.query("select language, time_zone, date_format, default_section_id from school_teacher_prefs where teacher_id = ?",
                (rs, n) -> new Prefs(rs.getString(1), rs.getString(2), rs.getString(3), rs.getObject(4) == null ? null : rs.getLong(4)), m.id());
        return l.isEmpty() ? defaultPrefs() : l.get(0);
    }

    private void ensurePrefsRow(Me m) {
        jdbc.update("insert into school_teacher_prefs (teacher_id, institution_id) values (?, ?) on conflict (teacher_id) do nothing", m.id(), inst());
    }

    private List<Qual> quals(Me m) {
        return jdbc.query("select id, title, institute, year_done, status from school_teacher_quals where teacher_id = ? order by coalesce(year_done, 0) desc, id desc",
                (rs, n) -> new Qual(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getObject(4) == null ? null : rs.getInt(4), rs.getString(5)), m.id());
    }

    public Profile saveProfile(ProfileBody b) {
        Me m = me();
        Map<String, String> e = new LinkedHashMap<>();
        String first = clip(b.firstName(), 100), last = clip(b.lastName(), 100);
        if (first == null) e.put("firstName", "Required.");
        if (last == null) e.put("lastName", "Required.");
        String phone = clip(b.phone(), 30);
        if (phone == null) e.put("phone", "Required.");
        else if (!phone.matches("[0-9+()\\-\\s]{6,30}")) e.put("phone", "Enter a valid phone number.");
        String about = clip(b.about(), 1000);
        if (!e.isEmpty()) throw new FieldErrorsException(e);
        String full = first + " " + last;
        jdbc.update("update teachers set full_name = ?, phone = ?, about = ? where id = ?", full, phone, about, m.id());
        jdbc.update("update users set full_name = ? where id = ?", full, current.principal().userId());
        audit.record("TEACHER_PROFILE_UPDATED", "TEACHER", m.id(), inst(), "Teacher updated own profile");
        return profile();
    }

    public Profile saveNotifications(NotifBody b) {
        Me m = me();
        ensurePrefsRow(m);
        jdbc.update("update school_teacher_prefs set n_assign_email = ?, n_assign_app = ?, n_parent_email = ?, n_parent_app = ?, n_announce_email = ?, n_announce_app = ?, updated_at = now() where teacher_id = ?",
                Boolean.TRUE.equals(b.assignEmail()), Boolean.TRUE.equals(b.assignApp()), Boolean.TRUE.equals(b.parentEmail()), Boolean.TRUE.equals(b.parentApp()),
                Boolean.TRUE.equals(b.announceEmail()), Boolean.TRUE.equals(b.announceApp()), m.id());
        return profile();
    }

    public Profile savePreferences(PrefsBody b) {
        Me m = me();
        Map<String, String> e = new LinkedHashMap<>();
        if (b.language() == null || !LANGS.contains(b.language())) e.put("language", "Choose a language.");
        if (b.timeZone() == null || !ZONES.contains(b.timeZone())) e.put("timeZone", "Choose a time zone.");
        if (b.dateFormat() == null || !DATE_FORMATS.contains(b.dateFormat())) e.put("dateFormat", "Choose a date format.");
        if (b.defaultSectionId() != null && sections(m).stream().noneMatch(s -> s.sectionId() == b.defaultSectionId())) e.put("defaultSectionId", "Choose one of your own classes.");
        if (!e.isEmpty()) throw new FieldErrorsException(e);
        ensurePrefsRow(m);
        jdbc.update("update school_teacher_prefs set language = ?, time_zone = ?, date_format = ?, default_section_id = ?, updated_at = now() where teacher_id = ?",
                b.language(), b.timeZone(), b.dateFormat(), b.defaultSectionId(), m.id());
        return profile();
    }

    public Profile addQual(QualBody b) {
        Me m = me();
        Map<String, String> e = new LinkedHashMap<>();
        String title = clip(b.title(), 120);
        if (title == null) e.put("title", "Required.");
        if (b.year() != null && (b.year() < 1950 || b.year() > today().getYear())) e.put("year", "Enter a valid year.");
        if (!e.isEmpty()) throw new FieldErrorsException(e);
        if (count("select count(*) from school_teacher_quals where teacher_id = ?", m.id()) >= 20) throw ApiException.conflict("You can list up to 20 qualifications.");
        jdbc.update("insert into school_teacher_quals (institution_id, teacher_id, title, institute, year_done) values (?,?,?,?,?)", inst(), m.id(), title, clip(b.institute(), 160), b.year());
        return profile();
    }

    public Profile deleteQual(Long id) {
        Me m = me();
        if (jdbc.update("delete from school_teacher_quals where id = ? and teacher_id = ?", id, m.id()) == 0) throw ApiException.notFound("Qualification");
        return profile();
    }

    // ------------------------------------------------------------------ home

    private boolean offDay(LocalDate d) { return !com.centram.classzy.common.WorkCalendar.load(jdbc, inst()).works(d); }

    private boolean holiday(LocalDate d) {
        return count("select count(*) from timetable_holidays where institution_id = ? and active and ? between start_date and end_date", inst(), Date.valueOf(d)) > 0;
    }

    private List<PeriodRow> schedule(Me m, int dow) {
        return jdbc.query("select sl.name, sl.start_time, sl.end_time, sl.slot_type, s.id, c.name || ' – ' || s.name, su.name, s.room from timetable_entries t"
                + " join timetable_slots sl on sl.id = t.slot_id join sections s on s.id = t.section_id join school_classes c on c.id = s.school_class_id join subjects su on su.id = t.subject_id"
                + " join timetable_publish p on p.section_id = s.id and p.status = 'PUBLISHED'"
                + " where t.teacher_id = ? and t.institution_id = ? and t.dow = ? and sl.active order by sl.start_time",
                (rs, n) -> {
                    LocalTime now = LocalTime.now(IST), st = rs.getTime(2).toLocalTime(), en = rs.getTime(3).toLocalTime();
                    String status = dow != today().getDayOfWeek().getValue() ? "UPCOMING" : !en.isAfter(now) ? "COMPLETED" : !st.isAfter(now) ? "ONGOING" : "UPCOMING";
                    return new PeriodRow(rs.getString(1), hm(rs.getTime(2)), hm(rs.getTime(3)), rs.getString(4), rs.getString(6), rs.getLong(5), rs.getString(7), rs.getString(8), status);
                }, m.id(), inst(), dow);
    }

    public Home home() {
        Me m = linkOrNull();
        LocalDate t = today();
        if (m == null) return new Home(false, t.toString(), null, null, null, null, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, List.of(), List.of(), List.of(), List.of(), List.of());
        List<SecOpt> secs = sections(m);
        List<PeriodRow> sched = holiday(t) || offDay(t) ? List.of() : schedule(m, t.getDayOfWeek().getValue());
        int students = 0, pending = 0, marked = 0, markable = 0;
        boolean schoolDay = !offDay(t) && !holiday(t);
        List<ClassChip> chips = new ArrayList<>();
        for (SecOpt s : secs) {
            int n = (int) count("select count(*) from students where institution_id = ? and section_id = ? and active", inst(), s.sectionId());
            students += n;
            chips.add(new ClassChip(s.label(), n));
            if (s.classTeacher()) {
                int k = (int) count("select count(*) from school_att_marks a join students st on st.id = a.student_id where st.section_id = ? and st.active and a.att_date = ?", s.sectionId(), Date.valueOf(t));
                markable += n; marked += k;
                if (k == 0 && schoolDay) pending++;
            }
        }
        int toGrade = (int) count("select count(distinct a.id) from school_assignments a where a.institution_id = ? and a.status = 'PUBLISHED' and exists (select 1 from timetable_entries te where te.teacher_id = ? and te.section_id = a.section_id and te.subject_id = a.subject_id)"
                + " and exists (select 1 from school_assignment_submissions x join students st on st.id = x.student_id where x.assignment_id = a.id and st.section_id = a.section_id and st.active and x.marks is null)", inst(), m.id());
        int marksPending = 0;
        for (ExamTask x : examTasks(m)) if (x.resultStatus().equals("DRAFT") && x.startDate().compareTo(t.toString()) <= 0) marksPending++;
        List<Todo> todo = new ArrayList<>();
        if (pending > 0) todo.add(new Todo("ATTENDANCE", "Enter Attendance", pending + (pending == 1 ? " class" : " classes") + " not marked today", "Due Today", "/teacher/attendance"));
        if (toGrade > 0) todo.add(new Todo("ASSIGNMENT", "Grade Assignments", toGrade + (toGrade == 1 ? " assignment has" : " assignments have") + " submissions waiting for marks", "To grade", "/teacher/assignments"));
        if (marksPending > 0) todo.add(new Todo("EXAM", "Enter Exam Marks", marksPending + " result sheet" + (marksPending == 1 ? " is" : "s are") + " still in draft", "Draft", "/teacher/exams"));
        List<EventRow> events = jdbc.query("select id, title, event_date, coalesce(end_date, event_date), start_time, location, category from school_events where institution_id = ? and coalesce(end_date, event_date) >= ? and audience in ('EVERYONE', 'STAFF') order by event_date, start_time nulls first limit 5",
                (rs, n) -> new EventRow(rs.getLong(1), rs.getString(2), day(rs.getDate(3)), day(rs.getDate(4)), hm(rs.getTime(5)), rs.getString(6), rs.getString(7)), inst(), Date.valueOf(t));
        String school = jdbc.query("select name from institutions where id = ?", (rs, n) -> rs.getString(1), inst()).stream().findFirst().orElse(null);
        String year = jdbc.query("select name from academic_years where institution_id = ? and active order by is_current desc, start_date desc limit 1", (rs, n) -> rs.getString(1), inst()).stream().findFirst().orElse(null);
        String desig = jdbc.query("select designation from teachers where id = ?", (rs, n) -> rs.getString(1), m.id()).stream().findFirst().orElse(null);
        int sent = (int) count("select count(*) from school_messages where institution_id = ? and created_by = ? and created_at > now() - interval '30 days'", inst(), actor());
        int done = (int) sched.stream().filter((p) -> "TEACHING".equals(p.type()) && "COMPLETED".equals(p.status())).count();
        return new Home(true, t.toString(), m.name(), desig, school, year, secs.size(), students, (int) sched.stream().filter((p) -> "TEACHING".equals(p.type())).count(), done,
                marked, markable, pending, toGrade, marksPending, sent, chips, sched, todo, events, notices(5));
    }

    private List<NoticeRow> notices(int limit) {
        return jdbc.query("select id, title, body, publish_date, audience from school_announcements where institution_id = ? and status = 'PUBLISHED' and publish_date <= ? and audience in ('EVERYONE', 'STAFF') order by publish_date desc, id desc limit ?",
                (rs, n) -> new NoticeRow(rs.getLong(1), rs.getString(2), rs.getString(3), day(rs.getDate(4)), rs.getString(5)), inst(), Date.valueOf(today()), limit);
    }

    // ------------------------------------------------------------------ classes

    /** studentId -> [attended, counted] over the last 90 days, using the school's own attendance rules. */
    private Map<Long, double[]> attendanceRates(Long sectionId) { return attendanceRates(sectionId, today().minusDays(90), today()); }

    private Map<Long, double[]> attendanceRates(Long sectionId, LocalDate from, LocalDate to) {
        Policy p = policy();
        Map<Long, double[]> out = new LinkedHashMap<>();
        jdbc.query("select a.student_id, sum(case when a.status = 'PRESENT' or (a.status = 'LATE' and ?) or (a.status = 'ON_LEAVE' and ?) then 1 else 0 end),"
                + " sum(case when a.status = 'ON_LEAVE' and not ? then 0 else 1 end) from school_att_marks a join students st on st.id = a.student_id"
                + " where st.institution_id = ? and st.section_id = ? and a.att_date between ? and ? group by a.student_id",
                (rs) -> { out.put(rs.getLong(1), new double[] { rs.getDouble(2), rs.getDouble(3) }); },
                p.late(), p.leave(), p.leave(), inst(), sectionId, Date.valueOf(from), Date.valueOf(to));
        return out;
    }

    private static Double pct(double[] r) { return r == null || r[1] <= 0 ? null : Math.round(r[0] * 1000.0 / r[1]) / 10.0; }

    private MyClass myClass(Me m, SecOpt s, List<PairOpt> ps) {
        Object[] r = jdbc.query("select coalesce(room, ''), (select count(*) from students st where st.section_id = sections.id and st.active), (select t.full_name from teachers t where t.id = sections.teacher_id), (select ay.name from academic_years ay join school_classes c on c.academic_year_id = ay.id where c.id = sections.school_class_id) from sections where id = ?", (rs, n) -> new Object[] { rs.getString(1), rs.getInt(2), rs.getString(3), rs.getString(4) }, s.sectionId()).get(0);
        List<String> subs = new ArrayList<>();
        for (PairOpt p : ps) if (p.sectionId() == s.sectionId()) subs.add(p.subject());
        Map<Long, double[]> rates = attendanceRates(s.sectionId());
        int min = policy().min(), risk = 0;
        double a = 0, d = 0;
        for (double[] v : rates.values()) { a += v[0]; d += v[1]; Double pc = pct(v); if (pc != null && pc < min) risk++; }
        String[] parts = s.label().split(" – ", 2);
        return new MyClass(s.sectionId(), s.classId(), parts[0], parts.length > 1 ? parts[1] : "", s.label(), ((String) r[0]).isEmpty() ? null : (String) r[0], (Integer) r[1], s.classTeacher(), subs, d <= 0 ? null : Math.round(a * 1000.0 / d) / 10.0, risk, (String) r[2], (String) r[3]);
    }

    @Transactional(readOnly = true)
    public List<MyClass> classes() {
        Me m = me();
        List<PairOpt> ps = pairs(m);
        List<MyClass> out = new ArrayList<>();
        for (SecOpt s : sections(m)) out.add(myClass(m, s, ps));
        return out;
    }

    @Transactional(readOnly = true)
    public Roster roster(Long sectionId) {
        Me m = me();
        SecOpt s = section(m, sectionId);
        Map<Long, double[]> rates = attendanceRates(sectionId);
        int min = policy().min();
        List<RosterRow> rows = jdbc.query("select id, admission_no, full_name, guardian_name, guardian_phone from students where institution_id = ? and section_id = ? and active order by admission_no, id", (rs, n) -> {
            Double pc = pct(rates.get(rs.getLong(1)));
            return new RosterRow(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5), pc, pc != null && pc < min);
        }, inst(), sectionId);
        return new Roster(myClass(m, s, pairs(m)), rows);
    }

    // ------------------------------------------------------------------ timetable

    @Transactional(readOnly = true)
    public Week week() {
        Me m = me();
        List<SlotRow> slots = jdbc.query("select id, name, start_time, end_time, slot_type from timetable_slots where institution_id = ? and active order by start_time, id",
                (rs, n) -> new SlotRow(rs.getLong(1), rs.getString(2), hm(rs.getTime(3)), hm(rs.getTime(4)), rs.getString(5)), inst());
        List<Cell> cells = jdbc.query("select t.dow, t.slot_id, s.id, c.name || ' – ' || s.name, su.name, s.room from timetable_entries t join sections s on s.id = t.section_id join school_classes c on c.id = s.school_class_id"
                + " join subjects su on su.id = t.subject_id join timetable_publish p on p.section_id = s.id and p.status = 'PUBLISHED' where t.teacher_id = ? and t.institution_id = ? order by t.dow, t.slot_id",
                (rs, n) -> new Cell(rs.getInt(1), rs.getLong(2), rs.getLong(3), rs.getString(4), rs.getString(5), rs.getString(6)), m.id(), inst());
        int hidden = (int) count("select count(distinct t.section_id) from timetable_entries t where t.teacher_id = ? and t.institution_id = ? and not exists (select 1 from timetable_publish p where p.section_id = t.section_id and p.status = 'PUBLISHED')", m.id(), inst());
        return new Week(slots, cells, hidden, cells.size());
    }

    /** One month of the teacher's timetable: lessons per day (published periods, none on a holiday) plus events and holidays. */
    @Transactional(readOnly = true)
    public Month month(String monthS) {
        YearMonth ym;
        try { ym = monthS == null || monthS.isBlank() ? YearMonth.from(today()) : YearMonth.parse(monthS.trim()); } catch (DateTimeParseException x) { throw ApiException.badRequest("Use a month like 2026-11."); }
        Week w = week();
        int[] perDow = new int[8];
        for (Cell c : w.cells()) {
            SlotRow sl = w.slots().stream().filter(x -> x.id() == c.slotId()).findFirst().orElse(null);
            if (sl != null && "TEACHING".equals(sl.type())) perDow[c.dow()]++;
        }
        List<EventRow> ev = calendar(ym.toString());
        List<MonthDay> days = new ArrayList<>();
        com.centram.classzy.common.WorkCalendar.Week week = com.centram.classzy.common.WorkCalendar.load(jdbc, inst());
        for (int d = 1; d <= ym.lengthOfMonth(); d++) {
            LocalDate date = ym.atDay(d);
            String ds = date.toString();
            String holiday = null;
            List<EventRow> own = new ArrayList<>();
            for (EventRow e : ev) {
                if (e.date().compareTo(ds) > 0 || e.endDate().compareTo(ds) < 0) continue;
                if ("HOLIDAY".equals(e.category())) holiday = e.title(); else own.add(e);
            }
            days.add(new MonthDay(ds, holiday != null || !week.works(date) ? 0 : perDow[date.getDayOfWeek().getValue()], holiday, own));
        }
        return new Month(ym.toString(), days);
    }

    // ------------------------------------------------------------------ attendance

    @Transactional(readOnly = true)
    public AttToday attendanceToday(String dateS) {
        Me m = me();
        LocalDate d;
        try { d = dateS == null || dateS.isBlank() ? today() : LocalDate.parse(dateS.trim()); } catch (DateTimeParseException x) { throw ApiException.badRequest("Use dates like 2026-11-30."); }
        List<AttSummary> rows = new ArrayList<>();
        List<Long> ids = new ArrayList<>();
        for (SecOpt s : sections(m)) {
            if (!s.classTeacher()) continue;
            ids.add(s.sectionId());
            int[] c = new int[5];
            jdbc.query("select a.status, count(*) from school_att_marks a join students st on st.id = a.student_id where st.section_id = ? and st.active and a.att_date = ? group by a.status", (rs) -> {
                int k = rs.getInt(2);
                switch (rs.getString(1)) { case "PRESENT" -> c[0] += k; case "ABSENT" -> c[1] += k; case "LATE" -> c[2] += k; default -> c[3] += k; }
            }, s.sectionId(), Date.valueOf(d));
            int total = (int) count("select count(*) from students where institution_id = ? and section_id = ? and active", inst(), s.sectionId());
            rows.add(new AttSummary(s.sectionId(), s.label(), total, c[0] + c[1] + c[2] + c[3], c[0], c[1], c[2], c[3]));
        }
        List<LeaveRow> leaves = new ArrayList<>();
        if (!ids.isEmpty()) {
            StringBuilder in = new StringBuilder();
            List<Object> a = new ArrayList<>(List.of(inst()));
            for (Long id : ids) { in.append(in.length() == 0 ? "?" : ",?"); a.add(id); }
            a.add(Date.valueOf(today().minusDays(14)));
            leaves = jdbc.query("select l.id, st.full_name, st.admission_no, c.name || ' – ' || s.name, l.leave_type, l.from_date, l.to_date, l.reason, l.status from school_att_leaves l join students st on st.id = l.student_id"
                    + " join sections s on s.id = st.section_id join school_classes c on c.id = s.school_class_id where l.institution_id = ? and st.section_id in (" + in + ") and (l.status = 'PENDING' or l.to_date >= ?) order by l.from_date desc, l.id desc limit 50",
                    (rs, n) -> new LeaveRow(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5), day(rs.getDate(6)), day(rs.getDate(7)), rs.getString(8), rs.getString(9)), a.toArray());
        }
        return new AttToday(d.toString(), rows, leaves);
    }

    @Transactional(readOnly = true)
    /** One class on one day: totals plus the students who weren't simply present. Any teacher of the class may read it. */
    public AttDaySummary attendanceSummary(String date, Long sectionId) {
        Me m = me();
        SecOpt sec = section(m, sectionId);
        AttnDto.Daily d = attendance.daily(date, sectionId);
        int present = 0, absent = 0, late = 0, leave = 0, marked = 0;
        List<AttException> ex = new ArrayList<>();
        for (AttnDto.DailyRow r : d.rows()) {
            String st = r.status();
            if (st == null || st.isBlank()) continue;
            marked++;
            switch (st) { case "PRESENT" -> present++; case "ABSENT" -> absent++; case "LATE" -> late++; case "ON_LEAVE" -> leave++; default -> { } }
            if (!"PRESENT".equals(st)) ex.add(new AttException(r.studentId(), r.admissionNo(), r.name(), st, r.remarks()));
        }
        return new AttDaySummary(d.day().date(), sec.label(), d.day().schoolDay(), d.day().reason(), sec.classTeacher() && d.editable(), d.rows().size(), marked, present, absent, late, leave, ex);
    }

    /** Per-student counts for one class over a date range, using the school's attendance policy for the percentage. */
    public AttReport attendanceReport(Long sectionId, String fromS, String toS) {
        Me m = me();
        SecOpt sec = section(m, sectionId);
        LocalDate from, to;
        try { from = LocalDate.parse(fromS.trim()); to = LocalDate.parse(toS.trim()); } catch (RuntimeException x) { throw ApiException.badRequest("Choose a valid date range."); }
        if (to.isBefore(from)) throw ApiException.badRequest("The end date is before the start date.");
        if (java.time.temporal.ChronoUnit.DAYS.between(from, to) > 366) throw ApiException.badRequest("Choose a range of up to one year.");
        AttnDto.Options o = attendance.options();
        List<AttReportRow> rows = jdbc.query("select s.id, s.admission_no, s.full_name, coalesce(sum((m.status = 'PRESENT')::int), 0), coalesce(sum((m.status = 'ABSENT')::int), 0), coalesce(sum((m.status = 'LATE')::int), 0), coalesce(sum((m.status = 'ON_LEAVE')::int), 0)"
                + " from students s left join school_att_marks m on m.student_id = s.id and m.att_date between ? and ? where s.institution_id = ? and s.section_id = ? and s.active group by s.id, s.admission_no, s.full_name order by s.full_name",
                (rs, n) -> {
                    int p = rs.getInt(4), a = rs.getInt(5), l = rs.getInt(6), v = rs.getInt(7);
                    int base = p + a + l + v;
                    double good = p + (o.countLate() ? l : 0) + (o.countLeave() ? v : 0);
                    double denom = a + p + (o.countLate() ? l : 0) + (o.countLeave() ? v : 0);
                    // late / leave days that don't count towards attendance are left out of both sides
                    return new AttReportRow(rs.getLong(1), rs.getString(2), rs.getString(3), p, a, l, v, base, denom <= 0 ? null : Math.round(good * 1000.0 / denom) / 10.0);
                }, java.sql.Date.valueOf(from), java.sql.Date.valueOf(to), inst(), sectionId);
        int days = jdbc.queryForObject("select count(distinct m.att_date) from school_att_marks m join students s on s.id = m.student_id where s.institution_id = ? and s.section_id = ? and m.att_date between ? and ?", Integer.class, inst(), sectionId, java.sql.Date.valueOf(from), java.sql.Date.valueOf(to));
        double gp = 0, gd = 0;
        for (AttReportRow r : rows) { if (r.pct() != null) { double den = r.absent() + r.present() + (o.countLate() ? r.late() : 0) + (o.countLeave() ? r.onLeave() : 0); gp += r.pct() * den / 100.0; gd += den; } }
        return new AttReport(sec.label(), from.toString(), to.toString(), o.minPercent(), rows.size(), days, gd <= 0 ? null : Math.round(gp * 1000.0 / gd) / 10.0, rows);
    }

    public AttnDto.Daily daily(String date, Long sectionId) {
        section(me(), sectionId);
        return attendance.daily(date, sectionId);
    }

    public AttnDto.Daily saveDaily(AttnDto.DailyBody b) {
        classTeacherSection(me(), b.sectionId());
        return attendance.saveDaily(b);
    }

    // ------------------------------------------------------------------ homework & assignments

    private static final String HW = "select h.id, h.title, h.description, h.section_id, sec.school_class_id, c.name, sec.name, h.subject_id, s.name, h.due_date, h.status, h.created_by, h.created_at"
            + " from school_homework h join sections sec on sec.id = h.section_id join school_classes c on c.id = sec.school_class_id join subjects s on s.id = h.subject_id";
    private static final String ASG = "select h.id, h.title, h.description, h.section_id, sec.school_class_id, c.name, sec.name, h.subject_id, s.name, h.due_date, h.max_marks, h.status,"
            + " (select count(*) from school_assignment_submissions x join students st on st.id = x.student_id where x.assignment_id = h.id and st.section_id = h.section_id and st.active),"
            + " (select count(*) from school_assignment_submissions x join students st on st.id = x.student_id where x.assignment_id = h.id and st.section_id = h.section_id and st.active and x.marks is not null),"
            + " (select count(*) from students st where st.section_id = h.section_id and st.active)"
            + " from school_assignments h join sections sec on sec.id = h.section_id join school_classes c on c.id = sec.school_class_id join subjects s on s.id = h.subject_id";
    private static final String MINE = " where h.institution_id = ? and exists (select 1 from timetable_entries te where te.teacher_id = ? and te.section_id = h.section_id and te.subject_id = h.subject_id)";

    @Transactional(readOnly = true)
    public List<HwRow> homework(Long sectionId, String status) {
        Me m = me();
        List<Object> a = new ArrayList<>(List.of(inst(), m.id()));
        StringBuilder w = new StringBuilder(MINE);
        if (sectionId != null) { w.append(" and h.section_id = ?"); a.add(sectionId); }
        if (status != null && !status.isBlank()) { w.append(" and h.status = ?"); a.add(status.trim().toUpperCase()); }
        return jdbc.query(HW + w + " order by h.due_date desc, h.id desc limit 200",
                (rs, n) -> new HwRow(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getLong(4), rs.getLong(5), rs.getString(6), rs.getString(7), rs.getLong(8), rs.getString(9), day(rs.getDate(10)), rs.getString(11), rs.getString(12), rs.getTimestamp(13).toInstant().toString()), a.toArray());
    }

    @Transactional(readOnly = true)
    public List<AsgRow> assignments(Long sectionId, String status) {
        Me m = me();
        List<Object> a = new ArrayList<>(List.of(inst(), m.id()));
        StringBuilder w = new StringBuilder(MINE);
        if (sectionId != null) { w.append(" and h.section_id = ?"); a.add(sectionId); }
        if (status != null && !status.isBlank()) { w.append(" and h.status = ?"); a.add(status.trim().toUpperCase()); }
        return jdbc.query(ASG + w + " order by h.due_date desc, h.id desc limit 200",
                (rs, n) -> new AsgRow(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getLong(4), rs.getLong(5), rs.getString(6), rs.getString(7), rs.getLong(8), rs.getString(9), day(rs.getDate(10)), rs.getInt(11), rs.getString(12), rs.getLong(13), rs.getLong(14), rs.getLong(15)), a.toArray());
    }

    /** The item must exist in this school and belong to a class + subject the teacher is timetabled for. */
    private void ownItem(Me m, String table, Long id) {
        List<long[]> r = jdbc.query("select section_id, subject_id from " + table + " where id = ? and institution_id = ?", (rs, n) -> new long[] { rs.getLong(1), rs.getLong(2) }, id, inst());
        if (r.isEmpty()) throw ApiException.notFound("Item");
        pair(m, r.get(0)[0], r.get(0)[1]);
    }

    public Map<String, Object> createHomework(HwBody b) { Me m = me(); pair(m, b.sectionId(), b.subjectId()); return work.createHomework(b); }
    public Map<String, Object> updateHomework(Long id, HwBody b) { Me m = me(); ownItem(m, "school_homework", id); pair(m, b.sectionId(), b.subjectId()); return work.updateHomework(id, b); }
    public Map<String, Object> homeworkStatus(Long id, String status) { ownItem(me(), "school_homework", id); return work.homeworkStatus(id, status); }
    public void deleteHomework(Long id) { ownItem(me(), "school_homework", id); work.deleteHomework(id); }

    public Map<String, Object> createAssignment(AsgBody b) { Me m = me(); pair(m, b.sectionId(), b.subjectId()); return work.createAssignment(b); }
    public Map<String, Object> updateAssignment(Long id, AsgBody b) { Me m = me(); ownItem(m, "school_assignments", id); pair(m, b.sectionId(), b.subjectId()); return work.updateAssignment(id, b); }
    public Map<String, Object> assignmentStatus(Long id, String status) { ownItem(me(), "school_assignments", id); return work.assignmentStatus(id, status); }
    public void deleteAssignment(Long id) { ownItem(me(), "school_assignments", id); work.deleteAssignment(id); }
    @Transactional(readOnly = true)
    public List<Submission> submissions(Long id) { ownItem(me(), "school_assignments", id); return work.submissions(id); }
    public Map<String, Object> saveSubmission(Long id, Long studentId, SubBody b) { ownItem(me(), "school_assignments", id); return work.saveSubmission(id, studentId, b); }

    // ------------------------------------------------------------------ examinations

    private List<ExamTask> examTasks(Me m) {
        return jdbc.query("select e.id, e.name, e.exam_type, e.start_date, e.end_date, s.id, c.name || ' – ' || s.name, su.id, su.name, p.exam_date, p.start_time, p.end_time, p.max_marks, coalesce(r.status, 'DRAFT'),"
                + " (select count(*) from school_exam_marks mk join students st on st.id = mk.student_id where mk.exam_id = e.id and mk.subject_id = su.id and st.section_id = s.id and st.active),"
                + " (select count(*) from students st where st.section_id = s.id and st.active)"
                + " from school_exams e join school_exam_sections es on es.exam_id = e.id join sections s on s.id = es.section_id join school_classes c on c.id = s.school_class_id"
                + " join (select distinct section_id, subject_id from timetable_entries where teacher_id = ?) tp on tp.section_id = s.id join subjects su on su.id = tp.subject_id"
                + " join class_subjects cs on cs.class_id = s.school_class_id and cs.subject_id = su.id"
                + " left join school_exam_papers p on p.exam_id = e.id and p.class_id = s.school_class_id and p.subject_id = su.id"
                + " left join school_exam_results r on r.exam_id = e.id and r.subject_id = su.id and r.section_id = s.id"
                + " where e.institution_id = ? and e.status = 'PUBLISHED' and s.active and" + YEAR + " order by e.start_date desc, e.id desc, c.name, s.name, su.name limit 300",
                (rs, n) -> new ExamTask(rs.getLong(1), rs.getString(2), rs.getString(3), day(rs.getDate(4)), day(rs.getDate(5)), rs.getLong(6), rs.getString(7), rs.getLong(8), rs.getString(9), day(rs.getDate(10)),
                        rs.getTime(11) == null ? null : hm(rs.getTime(11)) + " – " + hm(rs.getTime(12)), rs.getBigDecimal(13) == null ? null : rs.getBigDecimal(13).doubleValue(), rs.getString(14), rs.getInt(15), rs.getInt(16)),
                m.id(), inst(), inst());
    }

    @Transactional(readOnly = true)
    public List<ExamTask> exams() { return examTasks(me()); }

    @Transactional(readOnly = true)
    public ExamDto.Entry examEntry(Long examId, Long subjectId, Long sectionId) { pair(me(), sectionId, subjectId); return results.entry(examId, subjectId, sectionId); }
    public ExamDto.Entry saveMarks(Long examId, ExamDto.EntryBody b) { pair(me(), b.sectionId(), b.subjectId()); return results.save(examId, b); }
    public ExamDto.Entry submitMarks(Long examId, ExamDto.Ref r) { pair(me(), r.sectionId(), r.subjectId()); return results.submit(examId, r); }

    // ------------------------------------------------------------------ progress

    @Transactional(readOnly = true)
    public Progress progress(Long sectionId, Long subjectId) { return progress(sectionId, subjectId, null); }

    /** With a term, attendance covers the term's dates (up to today), exam averages use that term's exams, and assignments are those due in the term. */
    @Transactional(readOnly = true)
    public Progress progress(Long sectionId, Long subjectId, Long termId) {
        Me m = me();
        SecOpt s = section(m, sectionId);
        String subjectName = null;
        if (subjectId != null) subjectName = pair(m, sectionId, subjectId).subject();
        // Subject scope: the chosen subject, else every subject for the class teacher, else only the subjects this teacher teaches there.
        String scope; Object[] sp;
        if (subjectId != null) { scope = " = ?"; sp = new Object[] { subjectId }; }
        else if (s.classTeacher()) { scope = " in (select subject_id from class_subjects where class_id = ?)"; sp = new Object[] { s.classId() }; }
        else { scope = " in (select subject_id from timetable_entries where teacher_id = ? and section_id = ?)"; sp = new Object[] { m.id(), sectionId }; }
        LocalDate[] range = termRange(termId);
        Map<Long, double[]> att = range == null ? attendanceRates(sectionId) : attendanceRates(sectionId, range[0], range[1]);
        Map<Long, Double> exam = new LinkedHashMap<>();
        List<Object> ea = new ArrayList<>(List.of(sectionId, sectionId));
        for (Object o : sp) ea.add(o);
        if (termId != null) ea.add(termId);
        jdbc.query("select mk.student_id, avg(mk.marks / p.max_marks * 100) from school_exam_marks mk"
                + " join school_exam_results r on r.exam_id = mk.exam_id and r.subject_id = mk.subject_id and r.section_id = ? and r.status = 'APPROVED'"
                + " join students st on st.id = mk.student_id and st.section_id = ? join school_exam_papers p on p.exam_id = mk.exam_id and p.subject_id = mk.subject_id and p.class_id = st.school_class_id"
                + " where mk.marks is not null and mk.subject_id" + scope + (termId == null ? "" : " and exists (select 1 from school_exams ex where ex.id = mk.exam_id and ex.term_id = ?)") + " group by mk.student_id",
                (rs) -> { exam.put(rs.getLong(1), rs.getDouble(2)); }, ea.toArray());
        Map<Long, double[]> asg = new LinkedHashMap<>();
        jdbc.query("select st.id, count(distinct a.id), count(x.assignment_id), coalesce(avg(case when x.marks is not null then x.marks / a.max_marks * 100 end), -1) from students st"
                + " join school_assignments a on a.section_id = st.section_id and a.status = 'PUBLISHED' and a.subject_id" + scope + (range == null ? "" : " and a.due_date between ? and ?")
                + " left join school_assignment_submissions x on x.assignment_id = a.id and x.student_id = st.id where st.institution_id = ? and st.section_id = ? and st.active group by st.id",
                (rs) -> { asg.put(rs.getLong(1), new double[] { rs.getDouble(2), rs.getDouble(3), rs.getDouble(4) }); }, rebuild(range == null ? sp : rebuild(sp, Date.valueOf(range[0]), Date.valueOf(range[1])), inst(), sectionId));
        int min = policy().min();
        List<Object[]> scale = gradeScale();
        List<StudentProgress> rows = new ArrayList<>();
        double sa = 0, se = 0, sg = 0; int na = 0, ne = 0, ng = 0, risk = 0;
        for (Object[] st : jdbc.query("select id, admission_no, full_name from students where institution_id = ? and section_id = ? and active order by admission_no, id", (rs, n) -> new Object[] { rs.getLong(1), rs.getString(2), rs.getString(3) }, inst(), sectionId)) {
            long id = (Long) st[0];
            Double ap = pct(att.get(id));
            Double ep = exam.get(id) == null ? null : Math.round(exam.get(id) * 10.0) / 10.0;
            double[] g = asg.get(id);
            Double gp = g == null || g[2] < 0 ? null : Math.round(g[2] * 10.0) / 10.0;
            boolean r = (ap != null && ap < min) || (ep != null && ep < 35);
            if (ap != null) { sa += ap; na++; }
            if (ep != null) { se += ep; ne++; }
            if (gp != null) { sg += gp; ng++; }
            if (r) risk++;
            rows.add(new StudentProgress(id, (String) st[1], (String) st[2], ap, ep, gp, g == null ? 0 : (int) g[1], g == null ? 0 : (int) g[0], r, gradeIn(scale, ep)));
        }
        return new Progress(s.label(), subjectId, subjectName, rows.size(), na == 0 ? null : Math.round(sa * 10.0 / na) / 10.0, ne == 0 ? null : Math.round(se * 10.0 / ne) / 10.0, ng == 0 ? null : Math.round(sg * 10.0 / ng) / 10.0, risk, min, rows);
    }

    /** [start, end] of a term, with the end capped at today; null when no term is chosen. */
    private LocalDate[] termRange(Long termId) {
        if (termId == null) return null;
        List<LocalDate[]> r = jdbc.query("select start_date, end_date from terms where id = ? and institution_id = ?", (rs, n) -> new LocalDate[] { rs.getDate(1).toLocalDate(), rs.getDate(2).toLocalDate() }, termId, inst());
        if (r.isEmpty()) throw ApiException.notFound("Term");
        LocalDate[] t = r.get(0);
        if (t[1].isAfter(today())) t[1] = today();
        if (t[0].isAfter(t[1])) t[0] = t[1];
        return t;
    }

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

    private static Object[] rebuild(Object[] scope, Object... tail) {
        Object[] out = new Object[scope.length + tail.length];
        System.arraycopy(scope, 0, out, 0, scope.length);
        System.arraycopy(tail, 0, out, scope.length, tail.length);
        return out;
    }

    // ------------------------------------------------------------------ communication & calendar

    @Transactional(readOnly = true)
    public List<SentRow> sent() {
        me();
        return jdbc.query("select id, subject, audience_label, channel, status, coalesce(sent_at, scheduled_at, created_at), recipient_count from school_messages where institution_id = ? and created_by = ? order by id desc limit 50",
                (rs, n) -> new SentRow(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5), rs.getTimestamp(6).toInstant().toString(), rs.getInt(7)), inst(), actor());
    }

    public Map<String, Object> send(SendBody b) {
        Me m = me();
        SecOpt s = section(m, b.sectionId());
        return messages.send(new MsgDto.SendBody("SELECTED_CLASS", s.classId(), s.sectionId(), b.channel(), b.subject(), b.body(), null, null));
    }

    @Transactional(readOnly = true)
    public List<NoticeRow> announcements() { me(); return notices(50); }

    @Transactional(readOnly = true)
    public List<EventRow> calendar(String monthS) {
        Me m = me();
        YearMonth ym;
        try { ym = monthS == null || monthS.isBlank() ? YearMonth.from(today()) : YearMonth.parse(monthS.trim()); } catch (DateTimeParseException x) { throw ApiException.badRequest("Use a month like 2026-11."); }
        List<Long> secs = new ArrayList<>();
        for (SecOpt s : sections(m)) secs.add(s.sectionId());
        StringBuilder in = new StringBuilder("0");
        List<Object> a = new ArrayList<>(List.of(inst(), Date.valueOf(ym.atEndOfMonth()), Date.valueOf(ym.atDay(1))));
        for (Long id : secs) { in.append(",?"); a.add(id); }
        List<EventRow> ev = jdbc.query("select id, title, event_date, coalesce(end_date, event_date), start_time, location, category from school_events where institution_id = ? and event_date <= ? and coalesce(end_date, event_date) >= ?"
                + " and (audience in ('EVERYONE', 'STAFF') or section_id in (" + in + ")) order by event_date, start_time nulls first, id",
                (rs, n) -> new EventRow(rs.getLong(1), rs.getString(2), day(rs.getDate(3)), day(rs.getDate(4)), hm(rs.getTime(5)), rs.getString(6), rs.getString(7)), a.toArray());
        List<EventRow> out = new ArrayList<>(ev);
        out.addAll(jdbc.query("select id, name, start_date, end_date from timetable_holidays where institution_id = ? and active and start_date <= ? and end_date >= ? order by start_date",
                (rs, n) -> new EventRow(-rs.getLong(1), rs.getString(2), day(rs.getDate(3)), day(rs.getDate(4)), null, null, "HOLIDAY"), inst(), Date.valueOf(ym.atEndOfMonth()), Date.valueOf(ym.atDay(1))));
        // scheduled parent meetings of this teacher (Parent Meetings page)
        out.addAll(jdbc.query("select m.id, st.full_name, m.meeting_date, m.start_time, m.place from tch_meetings m join students st on st.id = m.student_id where m.institution_id = ? and m.teacher_id = ? and m.status = 'SCHEDULED' and m.meeting_date between ? and ? order by m.meeting_date, m.start_time",
                (rs, n) -> new EventRow(2_000_000_000L + rs.getLong(1), "Parent meeting – " + rs.getString(2), day(rs.getDate(3)), day(rs.getDate(3)), hm(rs.getTime(4)), rs.getString(5), "MEETING"), inst(), m.id(), Date.valueOf(ym.atDay(1)), Date.valueOf(ym.atEndOfMonth())));
        out.sort((x, y) -> x.date().compareTo(y.date()));
        return out;
    }
}
