package com.centram.classzy.school.teacher;

import java.sql.Date;
import java.time.LocalDate;
import java.time.YearMonth;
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
import com.centram.classzy.school.teacher.TchSetDto.*;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Teacher Settings: the pieces that sit next to the profile data in TchService (meeting reminders, theme, photo), password change,
 * a download of the teacher's own data and a calendar export. Name, phone, notification and display preferences reuse /api/teacher/profile/*.
 */
@Service
@Transactional
public class TchSetService {
    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private static final Set<String> THEMES = Set.of("SYSTEM", "LIGHT", "DARK");
    private static final Set<String> IMAGES = Set.of("image/png", "image/jpeg", "image/webp", "image/gif");

    private final JdbcTemplate jdbc;
    private final CurrentUser current;
    private final AuditService audit;
    private final TchService teacher;
    private final PasswordEncoder encoder;

    public TchSetService(JdbcTemplate jdbc, CurrentUser current, AuditService audit, TchService teacher, PasswordEncoder encoder) {
        this.jdbc = jdbc; this.current = current; this.audit = audit; this.teacher = teacher; this.encoder = encoder;
    }

    private long inst() { return current.institutionId(); }
    private void ensure(long me) { jdbc.update("insert into school_teacher_prefs (teacher_id, institution_id) values (?, ?) on conflict (teacher_id) do nothing", me, inst()); }

    @Transactional(readOnly = true)
    public Extras extras() {
        long me = teacher.teacherId();
        List<Extras> l = jdbc.query("select n_meet_email, n_meet_app, theme, photo_file_id from school_teacher_prefs where teacher_id = ?",
                (rs, n) -> new Extras(rs.getBoolean(1), rs.getBoolean(2), rs.getString(3), (Long) rs.getObject(4)), me);
        return l.isEmpty() ? new Extras(true, true, "SYSTEM", null) : l.get(0);
    }

    public Extras saveExtras(ExtrasBody b) {
        long me = teacher.teacherId();
        String theme = b.theme() == null ? "" : b.theme().trim().toUpperCase();
        if (!THEMES.contains(theme)) { Map<String, String> e = new LinkedHashMap<>(); e.put("theme", "Choose System, Light or Dark."); throw new FieldErrorsException(e); }
        ensure(me);
        jdbc.update("update school_teacher_prefs set n_meet_email = ?, n_meet_app = ?, theme = ?, updated_at = now() where teacher_id = ?", Boolean.TRUE.equals(b.meetEmail()), Boolean.TRUE.equals(b.meetApp()), theme, me);
        return extras();
    }

    public Extras setPhoto(PhotoBody b) {
        long me = teacher.teacherId();
        if (b == null || b.fileId() == null) throw ApiException.badRequest("Choose a photo first.");
        List<Object[]> f = jdbc.query("select content_type, size_bytes from school_files where id = ? and institution_id = ? and uploaded_by = ?",
                (rs, n) -> new Object[] { rs.getString(1), rs.getLong(2) }, b.fileId(), inst(), current.principal().email());
        if (f.isEmpty()) throw ApiException.badRequest("That photo is no longer available. Upload it again.");
        String ct = f.get(0)[0] == null ? "" : ((String) f.get(0)[0]).toLowerCase();
        if (!IMAGES.contains(ct)) throw ApiException.badRequest("Use a PNG, JPG, WebP or GIF image.");
        if ((Long) f.get(0)[1] > 2L * 1024 * 1024) throw ApiException.badRequest("The photo must be 2 MB or smaller.");
        ensure(me);
        jdbc.update("update school_teacher_prefs set photo_file_id = ?, updated_at = now() where teacher_id = ?", b.fileId(), me);
        audit.record("TEACHER_PHOTO_CHANGED", "TEACHER", me, inst(), teacher.teacherName() + " changed their profile photo");
        return extras();
    }

    public Extras removePhoto() {
        long me = teacher.teacherId();
        jdbc.update("update school_teacher_prefs set photo_file_id = null, updated_at = now() where teacher_id = ?", me);
        return extras();
    }

    public void changePassword(PasswordBody b) {
        teacher.teacherId();
        Map<String, String> e = new LinkedHashMap<>();
        String cur = b == null || b.current() == null ? "" : b.current();
        String next = b == null || b.next() == null ? "" : b.next();
        if (cur.isEmpty()) e.put("current", "Enter your current password.");
        if (next.length() < 8) e.put("next", "Use at least 8 characters.");
        else if (next.length() > 72) e.put("next", "Use 72 characters or fewer.");
        else if (!next.matches(".*[A-Za-z].*") || !next.matches(".*[0-9].*")) e.put("next", "Include at least one letter and one number.");
        else if (next.equals(cur)) e.put("next", "Choose a password different from the current one.");
        if (b == null || !next.equals(b.confirm())) e.put("confirm", "The two passwords don't match.");
        if (!e.isEmpty()) throw new FieldErrorsException(e);
        List<String> h = jdbc.query("select password_hash from users where id = ?", (rs, n) -> rs.getString(1), current.principal().userId());
        if (h.isEmpty() || !encoder.matches(cur, h.get(0))) { e.put("current", "That isn't your current password."); throw new FieldErrorsException(e); }
        jdbc.update("update users set password_hash = ? where id = ?", encoder.encode(next), current.principal().userId());
        jdbc.update("update user_profiles set must_change_password = false, password_changed_at = now() where user_id = ?", current.principal().userId());
        audit.record("PASSWORD_CHANGED", "USER", current.principal().userId(), inst(), teacher.teacherName() + " changed their password");
    }

    /** Everything the portal holds about this teacher's own work, as one JSON document. */
    @Transactional(readOnly = true)
    public Map<String, Object> export() {
        long me = teacher.teacherId();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("exportedOn", LocalDate.now(IST).toString());
        out.put("profile", teacher.profile());
        out.put("settings", extras());
        out.put("announcements", jdbc.queryForList("select title, category, target, status, publish_date, body from school_announcements where institution_id = ? and teacher_id = ? order by id", inst(), me));
        out.put("studentNotes", jdbc.queryForList("select student_id, category, note_date, note, follow_up_date, follow_up_status from tch_student_notes where institution_id = ? and teacher_id = ? order by id", inst(), me));
        out.put("parentMeetings", jdbc.queryForList("select student_id, topic, meeting_date, start_time, mode, status, outcome, outcome_notes from tch_meetings where institution_id = ? and teacher_id = ? order by meeting_date", inst(), me));
        out.put("messagesSent", jdbc.queryForList("select kind, subject, body, created_at from tch_messages where institution_id = ? and sender_teacher_id = ? order by id", inst(), me));
        out.put("resources", jdbc.queryForList("select title, resource_type, visibility, topic, created_at from tch_resources where institution_id = ? and teacher_id = ? order by id", inst(), me));
        audit.record("TEACHER_DATA_EXPORTED", "TEACHER", me, inst(), teacher.teacherName() + " downloaded their data");
        return out;
    }

    private static String esc(String s) { return s == null ? "" : s.replace("\\", "\\\\").replace(";", "\\;").replace(",", "\\,").replace("\r", "").replace("\n", "\\n"); }
    private static String d8(String iso) { return iso.replace("-", ""); }

    /** The teacher's calendar (school events, holidays, parent meetings) from last month to a year ahead, as an .ics file for Google Calendar, Outlook or Apple Calendar. */
    @Transactional(readOnly = true)
    public String calendarIcs() {
        teacher.teacherId();
        StringBuilder sb = new StringBuilder("BEGIN:VCALENDAR\r\nVERSION:2.0\r\nPRODID:-//Centram Classzy//Teacher Calendar//EN\r\nCALSCALE:GREGORIAN\r\nX-WR-CALNAME:Classzy – ").append(esc(teacher.teacherName())).append("\r\n");
        Set<String> seen = new HashSet<>();
        YearMonth ym = YearMonth.from(LocalDate.now(IST)).minusMonths(1);
        for (int i = 0; i < 14; i++, ym = ym.plusMonths(1)) {
            for (TchDto.EventRow ev : teacher.calendar(ym.toString())) {
                if (!seen.add(ev.id() + "|" + ev.date())) continue;
                sb.append("BEGIN:VEVENT\r\nUID:classzy-").append(ev.id()).append('-').append(d8(ev.date())).append("@classzy\r\nDTSTAMP:").append(java.time.ZonedDateTime.now(java.time.ZoneOffset.UTC).format(java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'"))).append("\r\n");
                if (ev.time() != null && ev.time().matches("\\d{2}:\\d{2}")) {
                    String t = ev.time().replace(":", "");
                    sb.append("DTSTART;TZID=Asia/Kolkata:").append(d8(ev.date())).append('T').append(t).append("00\r\n");
                    LocalDate day = LocalDate.parse(ev.date());
                    int hh = Integer.parseInt(ev.time().substring(0, 2)), mm = Integer.parseInt(ev.time().substring(3));
                    int endMin = Math.min(hh * 60 + mm + 60, 23 * 60 + 59);
                    sb.append("DTEND;TZID=Asia/Kolkata:").append(d8(day.toString())).append('T').append(String.format("%02d%02d00", endMin / 60, endMin % 60)).append("\r\n");
                } else {
                    sb.append("DTSTART;VALUE=DATE:").append(d8(ev.date())).append("\r\nDTEND;VALUE=DATE:").append(d8(LocalDate.parse(ev.endDate() == null ? ev.date() : ev.endDate()).plusDays(1).toString())).append("\r\n");
                }
                sb.append("SUMMARY:").append(esc(ev.title())).append("\r\n");
                if (ev.location() != null) sb.append("LOCATION:").append(esc(ev.location())).append("\r\n");
                sb.append("CATEGORIES:").append(esc(ev.category())).append("\r\nEND:VEVENT\r\n");
            }
        }
        return sb.append("END:VCALENDAR\r\n").toString();
    }
}
