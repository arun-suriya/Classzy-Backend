package com.centram.classzy.school.teacher;

import java.sql.Date;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.centram.classzy.audit.AuditService;
import com.centram.classzy.common.ApiException;
import com.centram.classzy.common.CurrentUser;
import com.centram.classzy.common.FieldErrorsException;
import com.centram.classzy.school.teacher.TchDto.Progress;
import com.centram.classzy.school.teacher.TchDto.SecOpt;
import com.centram.classzy.school.teacher.TchDto.StudentProgress;
import com.centram.classzy.school.teacher.TchStudentsDto.*;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The teacher's Students page. Everything is read from what the school already keeps: the class list and guardians (student records),
 * attendance (the school's attendance marks and rules), marks (approved exam results), leave (approved leave requests). Only the notes are new.
 */
@Service
@Transactional
public class TchStudentsService {
    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    static final Map<String, String> CATEGORIES = new LinkedHashMap<>();
    static {
        CATEGORIES.put("BEHAVIOUR", "Behaviour"); CATEGORIES.put("ACADEMIC", "Academic"); CATEGORIES.put("ATTENDANCE", "Attendance");
        CATEGORIES.put("HEALTH", "Health"); CATEGORIES.put("ACHIEVEMENT", "Achievement"); CATEGORIES.put("OTHER", "Other");
    }
    /** Below this exam average a student is flagged as needing support (the same line the Progress page uses for "at risk"). */
    private static final double SUPPORT_BELOW = 35;

    private final JdbcTemplate jdbc;
    private final CurrentUser current;
    private final AuditService audit;
    private final TchService teacher;
    private volatile String joinedColumn; // the students column that says when a student joined, if this school's table has one ("" = none)

    public TchStudentsService(JdbcTemplate jdbc, CurrentUser current, AuditService audit, TchService teacher) {
        this.jdbc = jdbc; this.current = current; this.audit = audit; this.teacher = teacher;
    }

    private long inst() { return current.institutionId(); }
    private static LocalDate today() { return LocalDate.now(IST); }
    private static String clip(String s, int max) { if (s == null) return null; String t = s.trim(); return t.isEmpty() ? null : (t.length() > max ? t.substring(0, max) : t); }
    private long count(String sql, Object... a) { Long n = jdbc.queryForObject(sql, Long.class, a); return n == null ? 0 : n; }
    private static void fail(Map<String, String> e) { if (!e.isEmpty()) throw new FieldErrorsException(e); }
    private static Double r1(Double v) { return v == null ? null : Math.round(v * 10.0) / 10.0; }
    private static String ds(Date d) { return d == null ? null : d.toLocalDate().toString(); }
    private static List<Code> categories() { List<Code> l = new ArrayList<>(); CATEGORIES.forEach((k, v) -> l.add(new Code(k, v))); return l; }

    /** "New" = joined in the last 30 days, judged from the admission date (or, failing that, the record's creation date). */
    private String joinedColumn() {
        String c = joinedColumn;
        if (c == null) {
            List<String> l = jdbc.query("select column_name from information_schema.columns where table_schema = current_schema() and table_name = 'students' and column_name in ('admission_date', 'created_at')"
                    + " order by case column_name when 'admission_date' then 0 else 1 end limit 1", (rs, n) -> rs.getString(1));
            c = l.isEmpty() ? "" : l.get(0);
            joinedColumn = c;
        }
        return c;
    }

    private Set<Long> ids(String sql, Object... a) { return new HashSet<>(jdbc.query(sql, (rs, n) -> rs.getLong(1), a)); }

    // ------------------------------------------------------------------ all students

    @Transactional(readOnly = true)
    public Overview overview(Long sectionId, String q) {
        SecOpt sec = teacher.requireSection(sectionId);
        Progress p = teacher.progressFor(sectionId, null, null);
        int min = p.minAttendance();
        Set<Long> leave = ids("select distinct l.student_id from school_att_leaves l join students s on s.id = l.student_id where s.institution_id = ? and s.section_id = ? and l.status = 'APPROVED' and ? between l.from_date and l.to_date",
                inst(), sectionId, Date.valueOf(today()));
        Set<Long> follow = ids("select distinct n.student_id from tch_student_notes n join students s on s.id = n.student_id where s.institution_id = ? and s.section_id = ? and n.follow_up_status = 'PENDING'", inst(), sectionId);
        String jc = joinedColumn();
        Set<Long> fresh = jc.isEmpty() ? Set.of() : ids("select id from students where institution_id = ? and section_id = ? and active and " + jc + "::date >= ?", inst(), sectionId, Date.valueOf(today().minusDays(30)));
        String needle = q == null ? "" : q.trim().toLowerCase();
        int alerts = 0, support = 0, onLeave = 0, news = 0;
        List<Row> rows = new ArrayList<>();
        for (StudentProgress s : p.rows()) {
            boolean low = s.attendancePct() != null && s.attendancePct() < min;
            boolean help = (s.examPct() != null && s.examPct() < SUPPORT_BELOW) || follow.contains(s.studentId());
            boolean away = leave.contains(s.studentId());
            boolean isNew = fresh.contains(s.studentId());
            if (low) alerts++;
            if (help) support++;
            if (away) onLeave++;
            if (isNew) news++;
            if (!needle.isEmpty() && !(s.name() + " " + s.admissionNo()).toLowerCase().contains(needle)) continue;
            rows.add(new Row(s.studentId(), s.admissionNo(), s.name(), away ? "ON_LEAVE" : "ACTIVE", s.attendancePct(), s.examPct(), s.grade(), low, help, isNew));
        }
        return new Overview(sec.label(), p.rows().size(), news, onLeave, alerts, support, min, rows, categories());
    }

    // ------------------------------------------------------------------ attendance history

    private record Stu(long id, String name, String admissionNo, long sectionId) {}

    private Stu student(Long studentId) {
        List<Stu> r = jdbc.query("select id, full_name, admission_no, section_id from students where id = ? and institution_id = ? and active",
                (rs, n) -> new Stu(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getLong(4)), studentId, inst());
        if (r.isEmpty() || r.get(0).sectionId() == 0) throw ApiException.notFound("Student");
        teacher.requireSection(r.get(0).sectionId());
        return r.get(0);
    }

    @Transactional(readOnly = true)
    public AttHistory history(Long studentId, String fromS, String toS) {
        Stu st = student(studentId);
        SecOpt sec = teacher.requireSection(st.sectionId());
        LocalDate from, to;
        try { from = LocalDate.parse(fromS.trim()); to = LocalDate.parse(toS.trim()); } catch (RuntimeException x) { throw ApiException.badRequest("Choose a valid date range."); }
        if (to.isBefore(from)) throw ApiException.badRequest("The end date can't be before the start date.");
        if (from.plusDays(400).isBefore(to)) throw ApiException.badRequest("Choose a range of up to 13 months.");
        List<Day> days = jdbc.query("select att_date, status, remarks from school_att_marks where student_id = ? and att_date between ? and ? order by att_date desc",
                (rs, n) -> new Day(ds(rs.getDate(1)), rs.getString(2), rs.getString(3)), studentId, Date.valueOf(from), Date.valueOf(to));
        int[] c = new int[4];
        for (Day d : days) switch (d.status()) { case "PRESENT" -> c[0]++; case "ABSENT" -> c[1]++; case "LATE" -> c[2]++; case "ON_LEAVE" -> c[3]++; default -> { } }
        double[] rate = teacher.attendanceIn(st.sectionId(), from, to).get(studentId);
        Double pct = rate == null || rate[1] <= 0 ? null : Math.round(rate[0] * 1000.0 / rate[1]) / 10.0;
        return new AttHistory(studentId, st.name(), sec.label(), from.toString(), to.toString(), c[0], c[1], c[2], c[3], pct, teacher.minAttendance(), days);
    }

    // ------------------------------------------------------------------ behaviour notes

    private static final String NOTE_SQL = "select n.id, s.id, s.full_name, s.admission_no, n.category, n.note_date, n.note, n.follow_up_date, n.follow_up_status, n.teacher_name, n.teacher_id from tch_student_notes n join students s on s.id = n.student_id";

    private NoteRow note(java.sql.ResultSet rs, long me) throws java.sql.SQLException {
        String cat = rs.getString(5), fs = rs.getString(9);
        LocalDate fu = rs.getDate(8) == null ? null : rs.getDate(8).toLocalDate();
        Long by = (Long) rs.getObject(11);
        return new NoteRow(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getString(4), cat, CATEGORIES.getOrDefault(cat, cat), ds(rs.getDate(6)), rs.getString(7), fu == null ? null : fu.toString(), fs,
                "PENDING".equals(fs) && fu != null && fu.isBefore(today()), rs.getString(10), by != null && by == me);
    }

    @Transactional(readOnly = true)
    public List<NoteRow> notes(Long sectionId, String category, Long studentId) {
        long me = teacher.teacherId();
        teacher.requireSection(sectionId);
        StringBuilder q = new StringBuilder(NOTE_SQL).append(" where s.institution_id = ? and s.section_id = ? and n.institution_id = ?");
        List<Object> a = new ArrayList<>(List.of(inst(), sectionId, inst()));
        if (category != null && !category.isBlank()) { q.append(" and n.category = ?"); a.add(category.trim().toUpperCase()); }
        if (studentId != null) { q.append(" and n.student_id = ?"); a.add(studentId); }
        q.append(" order by n.note_date desc, n.id desc limit 300");
        return jdbc.query(q.toString(), (rs, n) -> note(rs, me), a.toArray());
    }

    private void check(NoteBody b, Map<String, String> e) {
        if (b == null) throw ApiException.badRequest("Fill in the note.");
        if (b.category() == null || !CATEGORIES.containsKey(b.category().trim().toUpperCase())) e.put("category", "Choose a category.");
        LocalDate d = null, f = null;
        if (b.date() == null || b.date().isBlank()) e.put("date", "Choose the date.");
        else { try { d = LocalDate.parse(b.date().trim()); } catch (RuntimeException x) { e.put("date", "Choose a valid date."); } }
        if (d != null && d.isAfter(today())) e.put("date", "The date can't be in the future.");
        if (b.followUpDate() != null && !b.followUpDate().isBlank()) {
            try { f = LocalDate.parse(b.followUpDate().trim()); } catch (RuntimeException x) { e.put("followUpDate", "Choose a valid date."); }
            if (f != null && d != null && f.isBefore(d)) e.put("followUpDate", "The follow-up can't be before the note date.");
        }
        String t = clip(b.note(), 2000);
        if (t == null) e.put("note", "Write the note.");
    }

    public NoteRow addNote(NoteBody b) {
        long me = teacher.teacherId();
        String name = teacher.teacherName();
        Map<String, String> e = new LinkedHashMap<>();
        check(b, e);
        if (b != null && b.studentId() == null) e.put("studentId", "Choose a student.");
        fail(e);
        Stu st = student(b.studentId());
        LocalDate fu = b.followUpDate() == null || b.followUpDate().isBlank() ? null : LocalDate.parse(b.followUpDate().trim());
        Long id = jdbc.queryForObject("insert into tch_student_notes (institution_id, student_id, teacher_id, teacher_name, category, note_date, note, follow_up_date, follow_up_status) values (?, ?, ?, ?, ?, ?, ?, ?, ?) returning id", Long.class,
                inst(), st.id(), me, name, b.category().trim().toUpperCase(), Date.valueOf(LocalDate.parse(b.date().trim())), clip(b.note(), 2000), fu == null ? null : Date.valueOf(fu), fu == null ? "NONE" : "PENDING");
        audit.record("STUDENT_NOTE_ADDED", "STUDENT", st.id(), inst(), name + " added a " + CATEGORIES.get(b.category().trim().toUpperCase()).toLowerCase() + " note for " + st.name());
        return one(id, me);
    }

    private NoteRow one(Long id, long me) {
        return jdbc.query(NOTE_SQL + " where n.id = ? and n.institution_id = ?", (rs, n) -> note(rs, me), id, inst()).stream().findFirst().orElseThrow(() -> ApiException.notFound("Note"));
    }

    private void mine(Long id, long me) {
        List<Long> r = jdbc.query("select teacher_id from tch_student_notes where id = ? and institution_id = ?", (rs, n) -> (Long) rs.getObject(1), id, inst());
        if (r.isEmpty()) throw ApiException.notFound("Note");
        if (r.get(0) == null || r.get(0) != me) throw ApiException.conflict("Only the teacher who wrote this note can change it.");
    }

    public NoteRow updateNote(Long id, NoteBody b) {
        long me = teacher.teacherId();
        mine(id, me);
        Map<String, String> e = new LinkedHashMap<>();
        check(b, e);
        fail(e);
        LocalDate fu = b.followUpDate() == null || b.followUpDate().isBlank() ? null : LocalDate.parse(b.followUpDate().trim());
        // keep a completed follow-up completed when its date is unchanged; any other change re-opens it
        jdbc.update("update tch_student_notes set category = ?, note_date = ?, note = ?, follow_up_status = case when ?::date is null then 'NONE' when follow_up_status = 'COMPLETED' and follow_up_date = ?::date then 'COMPLETED' else 'PENDING' end,"
                + " completed_at = case when ?::date is not null and follow_up_status = 'COMPLETED' and follow_up_date = ?::date then completed_at else null end, follow_up_date = ?::date where id = ? and institution_id = ?",
                b.category().trim().toUpperCase(), Date.valueOf(LocalDate.parse(b.date().trim())), clip(b.note(), 2000), fu == null ? null : Date.valueOf(fu), fu == null ? null : Date.valueOf(fu),
                fu == null ? null : Date.valueOf(fu), fu == null ? null : Date.valueOf(fu), fu == null ? null : Date.valueOf(fu), id, inst());
        return one(id, me);
    }

    public NoteRow completeFollowUp(Long id) {
        long me = teacher.teacherId();
        mine(id, me);
        if (jdbc.update("update tch_student_notes set follow_up_status = 'COMPLETED', completed_at = now() where id = ? and institution_id = ? and follow_up_status = 'PENDING'", id, inst()) == 0)
            throw ApiException.conflict("This note has no pending follow-up.");
        return one(id, me);
    }

    public void deleteNote(Long id) {
        long me = teacher.teacherId();
        mine(id, me);
        jdbc.update("delete from tch_student_notes where id = ? and institution_id = ?", id, inst());
    }

    // ------------------------------------------------------------------ parent details

    @Transactional(readOnly = true)
    public List<Guardian> guardians(Long sectionId) {
        teacher.requireSection(sectionId);
        return jdbc.query("select id, admission_no, full_name, guardian_name, guardian_relation, guardian_phone from students where institution_id = ? and section_id = ? and active order by admission_no, id",
                (rs, n) -> new Guardian(rs.getLong(1), rs.getString(2), rs.getString(3), clip(rs.getString(4), 200), clip(rs.getString(5), 60), clip(rs.getString(6), 40)), inst(), sectionId);
    }
}
