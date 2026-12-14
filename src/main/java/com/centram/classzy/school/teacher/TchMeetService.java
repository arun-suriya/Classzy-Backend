package com.centram.classzy.school.teacher;

import java.sql.Date;
import java.sql.Time;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import com.centram.classzy.audit.AuditService;
import com.centram.classzy.common.ApiException;
import com.centram.classzy.common.CurrentUser;
import com.centram.classzy.common.FieldErrorsException;
import com.centram.classzy.school.teacher.TchCommDto.ThreadBody;
import com.centram.classzy.school.teacher.TchMeetDto.*;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Parent meetings. Scheduling checks the school's holidays and the teacher's own diary, and every invitation, change and cancellation is
 * recorded in the parent's message thread (Communication). A finished meeting adds a note to the student's Behaviour notes.
 * Parents have no login yet, so a parent's request is logged by the teacher.
 */
@Service
@Transactional
public class TchMeetService {
    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    static final Map<String, String> TOPICS = new LinkedHashMap<>();
    static final Map<String, String> OUTCOMES = new LinkedHashMap<>();
    static {
        TOPICS.put("PROGRESS", "Progress Discussion"); TOPICS.put("BEHAVIOUR", "Behaviour Concern"); TOPICS.put("ATTENDANCE", "Attendance Concern"); TOPICS.put("GENERAL", "General Discussion"); TOPICS.put("OTHER", "Other");
        OUTCOMES.put("ON_TRACK", "On Track"); OUTCOMES.put("IMPROVING", "Improving"); OUTCOMES.put("NEEDS_SUPPORT", "Needs Support"); OUTCOMES.put("CONCERN", "Concern"); OUTCOMES.put("NO_SHOW", "Parent did not attend");
    }
    private static final Set<String> MODES = Set.of("IN_PERSON", "ONLINE", "PHONE");
    private static final Set<Integer> DURATIONS = Set.of(15, 20, 30, 45, 60, 90);
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("EEE, dd MMM yyyy", Locale.ENGLISH);
    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("hh:mm a", Locale.ENGLISH);

    private final JdbcTemplate jdbc;
    private final CurrentUser current;
    private final AuditService audit;
    private final TchService teacher;
    private final TchCommService comm;

    public TchMeetService(JdbcTemplate jdbc, CurrentUser current, AuditService audit, TchService teacher, TchCommService comm) {
        this.jdbc = jdbc; this.current = current; this.audit = audit; this.teacher = teacher; this.comm = comm;
    }

    private long inst() { return current.institutionId(); }
    private static LocalDateTime now() { return LocalDateTime.now(IST); }
    private static String clip(String s, int max) { if (s == null) return null; String t = s.trim(); return t.isEmpty() ? null : (t.length() > max ? t.substring(0, max) : t); }
    private long count(String sql, Object... a) { Long n = jdbc.queryForObject(sql, Long.class, a); return n == null ? 0 : n; }
    private static void fail(Map<String, String> e) { if (!e.isEmpty()) throw new FieldErrorsException(e); }
    private static String hm(Time t) { return t == null ? null : t.toLocalTime().toString().substring(0, 5); }
    private static String ds(Date d) { return d == null ? null : d.toLocalDate().toString(); }

    // ------------------------------------------------------------------ reading

    private static final String SEL = "select m.id, m.meeting_date, m.start_time, m.duration_min, m.student_id, st.full_name, st.admission_no, c.name || ' – ' || s.name, m.guardian_name, m.guardian_relation, st.guardian_phone,"
            + " m.topic, m.mode, m.place, m.agenda, m.source, m.status, m.outcome, m.outcome_notes, m.follow_up_date, m.follow_up_status, m.requested_on, m.requested_time, m.status_note"
            + " from tch_meetings m join students st on st.id = m.student_id left join sections s on s.id = m.section_id left join school_classes c on c.id = s.school_class_id";

    private Row row(java.sql.ResultSet rs) throws java.sql.SQLException {
        LocalDate d = rs.getDate(2).toLocalDate();
        LocalTime t = rs.getTime(3).toLocalTime();
        int dur = rs.getInt(4);
        boolean ended = LocalDateTime.of(d, t).plusMinutes(dur).isBefore(now());
        return new Row(rs.getLong(1), d.toString(), t.toString().substring(0, 5), t.plusMinutes(dur).toString().substring(0, 5), dur, rs.getLong(5), rs.getString(6), rs.getString(7), rs.getString(8), rs.getString(9), rs.getString(10), rs.getString(11),
                rs.getString(12), rs.getString(13), rs.getString(14), rs.getString(15), rs.getString(16), rs.getString(17), rs.getString(18), rs.getString(19), ds(rs.getDate(20)), rs.getString(21), ds(rs.getDate(22)), hm(rs.getTime(23)), rs.getString(24), ended);
    }

    private static final String ENDS = "(m.meeting_date + m.start_time + m.duration_min * interval '1 minute')";

    @Transactional(readOnly = true)
    public Page list(String tab, Long sectionId, String from, String to, String status) {
        long me = teacher.teacherId();
        if (sectionId != null) teacher.requireSection(sectionId);
        Timestamp now = Timestamp.valueOf(now());
        StringBuilder w = new StringBuilder(" where m.institution_id = ? and m.teacher_id = ?");
        List<Object> a = new ArrayList<>(List.of(inst(), me));
        String order;
        switch (tab == null ? "UPCOMING" : tab.trim().toUpperCase()) {
            case "PAST" -> { w.append(" and (m.status in ('COMPLETED', 'CANCELLED') or (m.status = 'SCHEDULED' and ").append(ENDS).append(" < ?))"); a.add(now); order = " order by m.meeting_date desc, m.start_time desc, m.id desc"; }
            case "REQUESTS" -> {
                w.append(" and m.source = 'PARENT'");
                String s = status == null ? "" : status.trim().toUpperCase();
                if (s.equals("ACCEPTED")) w.append(" and m.status in ('SCHEDULED', 'COMPLETED')");
                else if (!s.isEmpty() && List.of("REQUESTED", "PROPOSED", "DECLINED", "CANCELLED").contains(s)) { w.append(" and m.status = ?"); a.add(s); }
                order = " order by case m.status when 'REQUESTED' then 0 when 'PROPOSED' then 1 else 2 end, m.meeting_date, m.start_time, m.id";
            }
            default -> { w.append(" and m.status = 'SCHEDULED' and ").append(ENDS).append(" >= ?"); a.add(now); order = " order by m.meeting_date, m.start_time, m.id"; }
        }
        if (sectionId != null) { w.append(" and m.section_id = ?"); a.add(sectionId); }
        try {
            if (from != null && !from.isBlank()) { w.append(" and m.meeting_date >= ?"); a.add(Date.valueOf(LocalDate.parse(from.trim()))); }
            if (to != null && !to.isBlank()) { w.append(" and m.meeting_date <= ?"); a.add(Date.valueOf(LocalDate.parse(to.trim()))); }
        } catch (RuntimeException x) { throw ApiException.badRequest("Choose a valid date range."); }
        List<Row> rows = jdbc.query(SEL + w + order + " limit 300", (rs, n) -> row(rs), a.toArray());
        return new Page(summary(me), rows);
    }

    private Summary summary(long me) {
        Timestamp now = Timestamp.valueOf(now());
        int up = (int) count("select count(*) from tch_meetings m where m.institution_id = ? and m.teacher_id = ? and m.status = 'SCHEDULED' and " + ENDS + " >= ?", inst(), me, now);
        int rq = (int) count("select count(*) from tch_meetings where institution_id = ? and teacher_id = ? and status = 'REQUESTED'", inst(), me);
        int done = (int) count("select count(*) from tch_meetings where institution_id = ? and teacher_id = ? and status = 'COMPLETED' and meeting_date >= ?", inst(), me, Date.valueOf(now().toLocalDate().minusDays(90)));
        int fu = (int) count("select count(*) from tch_meetings where institution_id = ? and teacher_id = ? and follow_up_status = 'PENDING'", inst(), me);
        return new Summary(up, rq, done, fu);
    }

    private Row one(Long id, long me) {
        return jdbc.query(SEL + " where m.id = ? and m.institution_id = ? and m.teacher_id = ?", (rs, n) -> row(rs), id, inst(), me).stream().findFirst().orElseThrow(() -> ApiException.notFound("Meeting"));
    }

    // ------------------------------------------------------------------ writing

    private record Stu(long id, String name, long sectionId, String guardian, String relation) {}

    private Stu student(Long studentId) {
        if (studentId == null) throw new FieldErrorsException(Map.of("studentId", "Choose a student."));
        List<Stu> r = jdbc.query("select id, full_name, section_id, guardian_name, guardian_relation from students where id = ? and institution_id = ? and active",
                (rs, n) -> new Stu(rs.getLong(1), rs.getString(2), rs.getLong(3), rs.getString(4), rs.getString(5)), studentId, inst());
        if (r.isEmpty() || r.get(0).sectionId() == 0) throw ApiException.notFound("Student");
        teacher.requireSection(r.get(0).sectionId());
        return r.get(0);
    }

    private record When(LocalDate date, LocalTime start, int duration, String mode, String place) {}

    /** Validates a slot (and the mode/place when asked) and checks holidays and the teacher's own diary. */
    private When when(String dateS, String timeS, Integer dur, String modeS, String placeS, boolean needPlace, Long ignoreId, long me, Map<String, String> e) {
        LocalDate d = null; LocalTime t = null;
        try { d = LocalDate.parse(dateS == null ? "" : dateS.trim()); } catch (RuntimeException x) { e.put("date", "Choose the date."); }
        try { t = LocalTime.parse(timeS == null ? "" : timeS.trim()); } catch (RuntimeException x) { e.put("startTime", "Choose the start time."); }
        int duration = dur == null ? 0 : dur;
        if (!DURATIONS.contains(duration)) e.put("duration", "Choose the duration.");
        String mode = modeS == null ? "" : modeS.trim().toUpperCase();
        String place = clip(placeS, 300);
        if (needPlace) {
            if (!MODES.contains(mode)) e.put("mode", "Choose the mode.");
            else if (mode.equals("ONLINE") && (place == null || !(place.startsWith("https://") || place.startsWith("http://")) || place.contains(" "))) e.put("place", "Enter the meeting link (starting with https://).");
            else if (mode.equals("IN_PERSON") && place == null) e.put("place", "Enter where you will meet.");
        }
        if (d != null && t != null && e.get("date") == null && e.get("startTime") == null) {
            if (d.isAfter(now().toLocalDate().plusYears(1))) e.put("date", "Choose a date within the next year.");
            else if (LocalDateTime.of(d, t).isBefore(now())) e.put("date", "Choose a date and time that haven't passed.");
            else if (count("select count(*) from timetable_holidays where institution_id = ? and active and ? between start_date and end_date", inst(), Date.valueOf(d)) > 0) e.put("date", "That day is a school holiday.");
            else if (duration > 0) {
                LocalTime end = t.plusMinutes(duration);
                if (!end.isAfter(t)) e.put("startTime", "The meeting must finish before midnight.");
                else if (count("select count(*) from tch_meetings where institution_id = ? and teacher_id = ? and status = 'SCHEDULED' and meeting_date = ? and id <> ? and start_time < ? and (start_time + duration_min * interval '1 minute') > ?",
                        inst(), me, Date.valueOf(d), ignoreId == null ? 0L : ignoreId, Time.valueOf(end), Time.valueOf(t)) > 0) e.put("startTime", "You already have a meeting at that time.");
            }
        }
        return e.isEmpty() ? new When(d, t, duration, mode, place) : null;
    }

    private static String topicLabel(String t) { return TOPICS.getOrDefault(t, t); }
    private static String modeLabel(String m) { return switch (m) { case "ONLINE" -> "online"; case "PHONE" -> "by phone"; default -> "in person"; }; }
    private static String slotText(LocalDate d, LocalTime t, int dur) { return DAY.format(d) + ", " + CLOCK.format(t).toUpperCase() + " (" + dur + " min)"; }

    private void tell(Stu s, String subject, String body) {
        comm.post(s.id(), new ThreadBody("OUT", subject, "Dear " + (s.guardian() == null || s.guardian().isBlank() ? "Parent/Guardian" : s.guardian()) + ",\n\n" + body + "\n\n– " + teacher.teacherName()));
    }

    public Row schedule(Body b) {
        long me = teacher.teacherId();
        String name = teacher.teacherName();
        if (b == null) throw ApiException.badRequest("Fill in the meeting details.");
        Map<String, String> e = new LinkedHashMap<>();
        Stu s = student(b.studentId());
        if (b.topic() == null || !TOPICS.containsKey(b.topic().trim().toUpperCase())) e.put("topic", "Choose the meeting type.");
        When w = when(b.date(), b.startTime(), b.duration(), b.mode(), b.place(), true, null, me, e);
        fail(e);
        String topic = b.topic().trim().toUpperCase();
        Long id = jdbc.queryForObject("insert into tch_meetings (institution_id, teacher_id, teacher_name, section_id, student_id, guardian_name, guardian_relation, topic, meeting_date, start_time, duration_min, mode, place, agenda) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) returning id", Long.class,
                inst(), me, name, s.sectionId(), s.id(), s.guardian(), s.relation(), topic, Date.valueOf(w.date()), Time.valueOf(w.start()), w.duration(), w.mode(), w.place(), clip(b.agenda(), 1000));
        tell(s, "Parent meeting invitation – " + topicLabel(topic), "I would like to meet you about " + s.name() + " (" + topicLabel(topic).toLowerCase() + ") on " + slotText(w.date(), w.start(), w.duration()) + ", " + modeLabel(w.mode())
                + (w.place() == null ? "" : " – " + w.place()) + "." + (clip(b.agenda(), 1000) == null ? "" : "\n\nAgenda: " + clip(b.agenda(), 1000)) + "\n\nPlease let me know if this time doesn't suit you.");
        audit.record("PARENT_MEETING_SCHEDULED", "STUDENT", s.id(), inst(), name + " scheduled a parent meeting about " + s.name() + " for " + w.date());
        return one(id, me);
    }

    /** A request the parent made by phone or note, logged by the teacher so it can be accepted, re-timed or declined. */
    public Row logRequest(Body b) {
        long me = teacher.teacherId();
        if (b == null) throw ApiException.badRequest("Fill in the request details.");
        Map<String, String> e = new LinkedHashMap<>();
        Stu s = student(b.studentId());
        if (b.topic() == null || !TOPICS.containsKey(b.topic().trim().toUpperCase())) e.put("topic", "Choose the topic.");
        String mode = b.mode() == null ? "IN_PERSON" : b.mode().trim().toUpperCase();
        if (!MODES.contains(mode)) e.put("mode", "Choose the mode.");
        When w = when(b.date(), b.startTime(), b.duration(), mode, null, false, null, me, e);
        fail(e);
        String topic = b.topic().trim().toUpperCase();
        Long id = jdbc.queryForObject("insert into tch_meetings (institution_id, teacher_id, teacher_name, section_id, student_id, guardian_name, guardian_relation, topic, meeting_date, start_time, duration_min, mode, agenda, source, status, requested_on, requested_time) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'PARENT', 'REQUESTED', ?, ?) returning id", Long.class,
                inst(), me, teacher.teacherName(), s.sectionId(), s.id(), s.guardian(), s.relation(), topic, Date.valueOf(w.date()), Time.valueOf(w.start()), w.duration(), mode, clip(b.agenda(), 1000), Date.valueOf(w.date()), Time.valueOf(w.start()));
        audit.record("PARENT_MEETING_REQUESTED", "STUDENT", s.id(), inst(), teacher.teacherName() + " logged a meeting request from the parent of " + s.name());
        return one(id, me);
    }

    private Row mutable(Long id, long me, String... allowed) {
        Row r = one(id, me);
        if (!List.of(allowed).contains(r.status())) throw ApiException.conflict("This meeting can't be changed any more.");
        return r;
    }

    /** Accepts a parent's request (optionally at a different time/place) and turns it into a scheduled meeting. */
    public Row accept(Long id, Slot b) {
        long me = teacher.teacherId();
        Row r = mutable(id, me, "REQUESTED", "PROPOSED");
        Stu s = student(r.studentId());
        Map<String, String> e = new LinkedHashMap<>();
        When w = when(b == null || b.date() == null ? r.date() : b.date(), b == null || b.startTime() == null ? r.start() : b.startTime(), b == null || b.duration() == null ? Integer.valueOf(r.duration()) : b.duration(),
                b == null || b.mode() == null ? r.mode() : b.mode(), b == null ? r.place() : b.place(), true, id, me, e);
        fail(e);
        jdbc.update("update tch_meetings set status = 'SCHEDULED', meeting_date = ?, start_time = ?, duration_min = ?, mode = ?, place = ?, status_note = null where id = ? and institution_id = ?",
                Date.valueOf(w.date()), Time.valueOf(w.start()), w.duration(), w.mode(), w.place(), id, inst());
        tell(s, "Meeting confirmed – " + topicLabel(r.topic()), "Your meeting request about " + s.name() + " is confirmed for " + slotText(w.date(), w.start(), w.duration()) + ", " + modeLabel(w.mode()) + (w.place() == null ? "" : " – " + w.place()) + ".");
        audit.record("PARENT_MEETING_ACCEPTED", "STUDENT", s.id(), inst(), teacher.teacherName() + " accepted a meeting request about " + s.name());
        return one(id, me);
    }

    public Row propose(Long id, Slot b) {
        long me = teacher.teacherId();
        Row r = mutable(id, me, "REQUESTED", "PROPOSED");
        Stu s = student(r.studentId());
        if (b == null) throw ApiException.badRequest("Choose a new time.");
        Map<String, String> e = new LinkedHashMap<>();
        When w = when(b.date(), b.startTime(), b.duration() == null ? Integer.valueOf(r.duration()) : b.duration(), r.mode(), null, false, id, me, e);
        fail(e);
        jdbc.update("update tch_meetings set status = 'PROPOSED', meeting_date = ?, start_time = ?, duration_min = ? where id = ? and institution_id = ?", Date.valueOf(w.date()), Time.valueOf(w.start()), w.duration(), id, inst());
        tell(s, "New meeting time proposed – " + topicLabel(r.topic()), "About your meeting request for " + s.name() + ": could we meet on " + slotText(w.date(), w.start(), w.duration()) + " instead? Please let me know if that works for you.");
        return one(id, me);
    }

    public Row decline(Long id, Reason b) {
        long me = teacher.teacherId();
        Row r = mutable(id, me, "REQUESTED", "PROPOSED");
        Stu s = student(r.studentId());
        String why = b == null ? null : clip(b.reason(), 300);
        jdbc.update("update tch_meetings set status = 'DECLINED', status_note = ? where id = ? and institution_id = ?", why, id, inst());
        tell(s, "Meeting request – " + topicLabel(r.topic()), "I'm sorry, I can't take up your meeting request about " + s.name() + " at this time." + (why == null ? "" : " " + why) + " Please contact the school office to arrange another time.");
        return one(id, me);
    }

    public Row reschedule(Long id, Slot b) {
        long me = teacher.teacherId();
        Row r = mutable(id, me, "SCHEDULED");
        if (r.ended()) throw ApiException.conflict("This meeting time has passed. Record its outcome instead.");
        Stu s = student(r.studentId());
        if (b == null) throw ApiException.badRequest("Choose a new time.");
        Map<String, String> e = new LinkedHashMap<>();
        When w = when(b.date(), b.startTime(), b.duration() == null ? Integer.valueOf(r.duration()) : b.duration(), b.mode() == null ? r.mode() : b.mode(), b.mode() == null && b.place() == null ? r.place() : b.place(), true, id, me, e);
        fail(e);
        jdbc.update("update tch_meetings set meeting_date = ?, start_time = ?, duration_min = ?, mode = ?, place = ? where id = ? and institution_id = ?", Date.valueOf(w.date()), Time.valueOf(w.start()), w.duration(), w.mode(), w.place(), id, inst());
        tell(s, "Meeting rescheduled – " + topicLabel(r.topic()), "Our meeting about " + s.name() + " has moved from " + slotText(LocalDate.parse(r.date()), LocalTime.parse(r.start()), r.duration()) + " to " + slotText(w.date(), w.start(), w.duration()) + ", " + modeLabel(w.mode()) + (w.place() == null ? "" : " – " + w.place()) + ".");
        audit.record("PARENT_MEETING_RESCHEDULED", "STUDENT", s.id(), inst(), teacher.teacherName() + " rescheduled a parent meeting about " + s.name());
        return one(id, me);
    }

    public Row cancel(Long id, Reason b) {
        long me = teacher.teacherId();
        Row r = mutable(id, me, "SCHEDULED");
        Stu s = student(r.studentId());
        String why = b == null ? null : clip(b.reason(), 300);
        jdbc.update("update tch_meetings set status = 'CANCELLED', status_note = ? where id = ? and institution_id = ?", why, id, inst());
        tell(s, "Meeting cancelled – " + topicLabel(r.topic()), "Our meeting about " + s.name() + " on " + slotText(LocalDate.parse(r.date()), LocalTime.parse(r.start()), r.duration()) + " has been cancelled." + (why == null ? "" : " " + why));
        return one(id, me);
    }

    /** Records how a meeting went. It adds a note to the student's Behaviour notes so every teacher of the class can see it. */
    public Row complete(Long id, Outcome b) {
        long me = teacher.teacherId();
        Row r = mutable(id, me, "SCHEDULED");
        if (LocalDateTime.of(LocalDate.parse(r.date()), LocalTime.parse(r.start())).isAfter(now())) throw ApiException.conflict("This meeting hasn't started yet.");
        Map<String, String> e = new LinkedHashMap<>();
        if (b == null || b.outcome() == null || !OUTCOMES.containsKey(b.outcome().trim().toUpperCase())) e.put("outcome", "Choose the outcome.");
        LocalDate fu = null;
        if (b != null && b.followUpDate() != null && !b.followUpDate().isBlank()) {
            try { fu = LocalDate.parse(b.followUpDate().trim()); } catch (RuntimeException x) { e.put("followUpDate", "Choose a valid date."); }
            if (fu != null && fu.isBefore(LocalDate.parse(r.date()))) e.put("followUpDate", "The follow-up can't be before the meeting.");
        }
        fail(e);
        String out = b.outcome().trim().toUpperCase();
        String notes = clip(b.notes(), 2000);
        jdbc.update("update tch_meetings set status = 'COMPLETED', outcome = ?, outcome_notes = ?, follow_up_date = ?, follow_up_status = ? where id = ? and institution_id = ?", out, notes, fu == null ? null : Date.valueOf(fu), fu == null ? "NONE" : "PENDING", id, inst());
        String cat = switch (r.topic()) { case "PROGRESS" -> "ACADEMIC"; case "BEHAVIOUR" -> "BEHAVIOUR"; case "ATTENDANCE" -> "ATTENDANCE"; default -> "OTHER"; };
        String text = "Parent meeting (" + topicLabel(r.topic()) + "): " + OUTCOMES.get(out) + "." + (notes == null ? "" : " " + notes);
        jdbc.update("insert into tch_student_notes (institution_id, student_id, teacher_id, teacher_name, category, note_date, note) values (?, ?, ?, ?, ?, ?, ?)",
                inst(), r.studentId(), me, teacher.teacherName(), cat, Date.valueOf(LocalDate.parse(r.date())), text.length() > 2000 ? text.substring(0, 2000) : text);
        audit.record("PARENT_MEETING_COMPLETED", "STUDENT", r.studentId(), inst(), teacher.teacherName() + " recorded the outcome of a parent meeting about " + r.student());
        return one(id, me);
    }

    public Row completeFollowUp(Long id) {
        long me = teacher.teacherId();
        one(id, me);
        if (jdbc.update("update tch_meetings set follow_up_status = 'COMPLETED' where id = ? and institution_id = ? and teacher_id = ? and follow_up_status = 'PENDING'", id, inst(), me) == 0) throw ApiException.conflict("This meeting has no pending follow-up.");
        return one(id, me);
    }
}
