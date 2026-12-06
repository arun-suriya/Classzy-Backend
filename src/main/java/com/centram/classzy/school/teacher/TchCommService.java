package com.centram.classzy.school.teacher;

import java.sql.Date;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.centram.classzy.audit.AuditService;
import com.centram.classzy.common.ApiException;
import com.centram.classzy.common.CurrentUser;
import com.centram.classzy.common.FieldErrorsException;
import com.centram.classzy.school.comm.NotifyService;
import com.centram.classzy.school.teacher.TchCommDto.*;
import com.centram.classzy.school.teacher.TchDto.SecOpt;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** A teacher's messages (inbox, office, colleagues, parent threads) and the announcements they post for their own classes. */
@Service
@Transactional
public class TchCommService {
    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");

    private final JdbcTemplate jdbc;
    private final CurrentUser current;
    private final AuditService audit;
    private final TchService teacher;
    private final TchBankService bank;
    private final NotifyService notify;

    public TchCommService(JdbcTemplate jdbc, CurrentUser current, AuditService audit, TchService teacher, TchBankService bank, NotifyService notify) {
        this.jdbc = jdbc; this.current = current; this.audit = audit; this.teacher = teacher; this.bank = bank; this.notify = notify;
    }

    private long inst() { return current.institutionId(); }
    private static String clip(String s, int max) { if (s == null) return null; String t = s.trim(); return t.isEmpty() ? null : (t.length() > max ? t.substring(0, max) : t); }
    private long count(String sql, Object... a) { Long n = jdbc.queryForObject(sql, Long.class, a); return n == null ? 0 : n; }
    private static String ts(java.sql.Timestamp t) { return t == null ? null : t.toInstant().toString(); }
    private static void fail(Map<String, String> e) { if (!e.isEmpty()) throw new FieldErrorsException(e); }

    static String toHtml(String plain) {
        String[] paras = plain.trim().replace("\r", "").split("\n\\s*\n");
        StringBuilder b = new StringBuilder();
        for (String p : paras) b.append("<p>").append(p.trim().replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\n", "<br>")).append("</p>");
        return b.toString();
    }

    static String toText(String html) {
        if (html == null) return "";
        return html.replaceAll("(?i)<br\\s*/?>", "\n").replaceAll("(?i)</p>\\s*<p>", "\n\n").replaceAll("(?i)</(p|div|li)>", "\n").replaceAll("<[^>]+>", "")
                .replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&").trim();
    }

    // ------------------------------------------------------------------ messages

    @Transactional(readOnly = true)
    public List<InboxRow> inbox() {
        long me = teacher.teacherId();
        return jdbc.query("select 'T', m.id, m.sender_label, m.subject, m.created_at, r.message_id is null, m.file_id is not null from tch_messages m"
                + " left join tch_inbox_reads r on r.teacher_id = ? and r.source = 'T' and r.message_id = m.id where m.institution_id = ? and m.recipient_teacher_id = ?"
                + " union all select 'S', sm.id, 'School Admin', sm.subject, coalesce(sm.sent_at, sm.created_at), r.message_id is null, false from school_messages sm"
                + " left join tch_inbox_reads r on r.teacher_id = ? and r.source = 'S' and r.message_id = sm.id where sm.institution_id = ? and sm.audience_kind = 'STAFF' and sm.status = 'SENT'"
                + " order by 5 desc limit 200",
                (rs, n) -> new InboxRow(rs.getString(1), rs.getLong(2), rs.getString(3), rs.getString(4), ts(rs.getTimestamp(5)), rs.getBoolean(6), rs.getBoolean(7)), me, inst(), me, me, inst());
    }

    @Transactional(readOnly = true)
    public long unreadCount() { return inbox().stream().filter(InboxRow::unread).count(); }

    @Transactional(readOnly = true)
    public List<OutRow> outbox() {
        long me = teacher.teacherId();
        String actor = current.principal().email();
        return jdbc.query("select 'T', m.id, case m.kind when 'ADMIN' then 'School Admin' when 'TEACHER' then coalesce((select t.full_name from teachers t where t.id = m.recipient_teacher_id), 'Colleague')"
                + " else 'Parent of ' || coalesce((select st.full_name from students st where st.id = m.student_id), 'student') end, m.subject, m.created_at from tch_messages m"
                + " where m.institution_id = ? and m.sender_teacher_id = ? and m.direction = 'OUT'"
                + " union all select 'S', sm.id, sm.audience_label, sm.subject, coalesce(sm.sent_at, sm.created_at) from school_messages sm where sm.institution_id = ? and sm.created_by = ?"
                + " order by 5 desc limit 100",
                (rs, n) -> new OutRow(rs.getString(1), rs.getLong(2), rs.getString(3), rs.getString(4), ts(rs.getTimestamp(5))), inst(), me, inst(), actor);
    }

    public MessageDetail message(String source, Long id) {
        long me = teacher.teacherId();
        if ("S".equals(source)) {
            List<Object[]> r = jdbc.query("select subject, body, coalesce(sent_at, created_at), audience_kind, created_by, audience_label from school_messages where id = ? and institution_id = ?", (rs, n) -> new Object[] { rs.getString(1), rs.getString(2), rs.getTimestamp(3), rs.getString(4), rs.getString(5), rs.getString(6) }, id, inst());
            if (r.isEmpty()) throw ApiException.notFound("Message");
            Object[] x = r.get(0);
            boolean mine = current.principal().email().equals(x[4]);
            if (!"STAFF".equals(x[3]) && !mine) throw ApiException.notFound("Message");
            if (!mine) markRead(me, "S", id);
            return new MessageDetail("S", id, mine ? "You" : "School Admin", (String) x[5], (String) x[0], toText((String) x[1]), ts((java.sql.Timestamp) x[2]), null, null);
        }
        if (!"T".equals(source)) throw ApiException.notFound("Message");
        List<Object[]> r = jdbc.query("select m.subject, m.body, m.created_at, m.sender_label, m.sender_teacher_id, m.recipient_teacher_id, m.kind, m.student_id, m.file_id, f.file_name,"
                + " (select t.full_name from teachers t where t.id = m.recipient_teacher_id), (select st.full_name from students st where st.id = m.student_id)"
                + " from tch_messages m left join school_files f on f.id = m.file_id where m.id = ? and m.institution_id = ?",
                (rs, n) -> new Object[] { rs.getString(1), rs.getString(2), rs.getTimestamp(3), rs.getString(4), (Long) rs.getObject(5), (Long) rs.getObject(6), rs.getString(7), rs.getObject(8), (Long) rs.getObject(9), rs.getString(10), rs.getString(11), rs.getString(12) }, id, inst());
        if (r.isEmpty()) throw ApiException.notFound("Message");
        Object[] x = r.get(0);
        boolean toMe = x[5] != null && (Long) x[5] == me, fromMe = x[4] != null && (Long) x[4] == me;
        if (!toMe && !fromMe) throw ApiException.notFound("Message");
        if (toMe) markRead(me, "T", id);
        String kind = (String) x[6];
        String to = "ADMIN".equals(kind) ? "School Admin" : "TEACHER".equals(kind) ? (String) x[10] : "Parent of " + x[11];
        return new MessageDetail("T", id, fromMe ? "You" : (String) x[3], toMe && !fromMe ? "You" : to, (String) x[0], (String) x[1], ts((java.sql.Timestamp) x[2]), (Long) x[8], (String) x[9]);
    }

    private void markRead(long me, String source, Long id) {
        jdbc.update("insert into tch_inbox_reads (teacher_id, source, message_id) values (?, ?, ?) on conflict do nothing", me, source, id);
    }

    public void markAllRead() {
        long me = teacher.teacherId();
        for (InboxRow r : inbox()) if (r.unread()) markRead(me, r.source(), r.id());
    }

    @Transactional(readOnly = true)
    public List<RecipientOpt> recipients() {
        long me = teacher.teacherId();
        List<RecipientOpt> out = new ArrayList<>();
        out.add(new RecipientOpt("ADMIN", null, "School Admin"));
        for (SecOpt s : teacher.mySections()) out.add(new RecipientOpt("CLASS", s.sectionId(), "Parents of " + s.label()));
        out.addAll(jdbc.query("select id, full_name from teachers where institution_id = ? and active and id <> ? order by full_name", (rs, n) -> new RecipientOpt("TEACHER", rs.getLong(1), rs.getString(2)), inst(), me));
        return out;
    }

    public Map<String, Object> compose(ComposeBody b) {
        long me = teacher.teacherId();
        String name = teacher.teacherName();
        Map<String, String> e = new LinkedHashMap<>();
        String kind = b.kind() == null ? "" : b.kind().trim().toUpperCase();
        String subject = clip(b.subject(), 200), body = clip(b.body(), 5000);
        if (!List.of("ADMIN", "TEACHER", "CLASS").contains(kind)) e.put("to", "Choose who to send this to.");
        if (subject == null) e.put("subject", "Required.");
        if (body == null) e.put("body", "Write your message.");
        fail(e);
        if (kind.equals("CLASS")) {
            if (b.fileId() != null) throw new FieldErrorsException(Map.of("fileId", "Files can't be attached to class messages yet."));
            return teacher.send(new TchDto.SendBody(b.id(), "IN_APP", subject, body));
        }
        long file = bank.fileOrNull(b.fileId());
        Long to = null;
        if (kind.equals("TEACHER")) {
            if (b.id() == null || b.id() == me || count("select count(*) from teachers where id = ? and institution_id = ? and active", b.id(), inst()) == 0) throw new FieldErrorsException(Map.of("to", "Choose a colleague."));
            to = b.id();
        }
        Long id = jdbc.queryForObject("insert into tch_messages (institution_id, kind, direction, sender_teacher_id, sender_label, recipient_teacher_id, subject, body, file_id) values (?, ?, 'OUT', ?, ?, ?, ?, ?, ?) returning id", Long.class,
                inst(), kind, me, name, to, subject, body, file == 0 ? null : file);
        if (kind.equals("ADMIN")) notify.add(inst(), "MESSAGE", "Message from " + name, subject + " – " + body, "/school/communication");
        audit.record("TEACHER_MESSAGE", "MESSAGE", id, inst(), name + " sent \"" + subject + "\" to " + (kind.equals("ADMIN") ? "the school office" : "a colleague"));
        return Map.of("id", id, "recipients", 1);
    }

    // ------------------------------------------------------------------ parents

    @Transactional(readOnly = true)
    public List<ParentRow> parents(Long sectionId, Long studentId) {
        teacher.requireSection(sectionId);
        List<Object> a = new ArrayList<>(List.of(sectionId, inst()));
        String f = "";
        if (studentId != null) { f = " and st.id = ?"; a.add(studentId); }
        return jdbc.query("select st.id, st.admission_no, st.full_name, st.guardian_name, st.guardian_relation, st.guardian_phone,"
                + " (select max(m.created_at) from tch_messages m where m.student_id = st.id and m.kind = 'PARENT'), (select count(*) from tch_messages m where m.student_id = st.id and m.kind = 'PARENT')"
                + " from students st where st.section_id = ? and st.institution_id = ? and st.active" + f + " order by st.admission_no, st.id",
                (rs, n) -> new ParentRow(rs.getLong(1), rs.getString(2), rs.getString(3), guardian(rs.getString(4), rs.getString(5)), rs.getString(6), ts(rs.getTimestamp(7)), rs.getInt(8)), a.toArray());
    }

    private static String guardian(String name, String relation) {
        if (name == null || name.isBlank()) return null;
        return relation == null || relation.isBlank() ? name : name + " (" + relation + ")";
    }

    private Object[] studentOf(Long studentId) {
        List<Object[]> r = jdbc.query("select st.id, st.full_name, st.section_id, st.guardian_name, st.guardian_relation, st.guardian_phone from students st where st.id = ? and st.institution_id = ? and st.active",
                (rs, n) -> new Object[] { rs.getLong(1), rs.getString(2), (Long) rs.getObject(3), guardian(rs.getString(4), rs.getString(5)), rs.getString(6) }, studentId, inst());
        if (r.isEmpty()) throw ApiException.notFound("Student");
        Object[] s = r.get(0);
        if (s[2] == null) throw ApiException.conflict("This student isn't in a class yet.");
        return s;
    }

    @Transactional(readOnly = true)
    public ParentThread thread(Long studentId) {
        Object[] s = studentOf(studentId);
        SecOpt sec = teacher.requireSection((Long) s[2]);
        List<ThreadMsg> msgs = jdbc.query("select m.id, m.direction, m.sender_label, m.subject, m.body, m.created_at, m.file_id, f.file_name from tch_messages m left join school_files f on f.id = m.file_id"
                + " where m.student_id = ? and m.kind = 'PARENT' and m.institution_id = ? order by m.created_at, m.id",
                (rs, n) -> new ThreadMsg(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5), ts(rs.getTimestamp(6)), (Long) rs.getObject(7), rs.getString(8)), studentId, inst());
        return new ParentThread(studentId, (String) s[1], (String) s[3], (String) s[4], sec.label(), msgs);
    }

    public ParentThread post(Long studentId, ThreadBody b) {
        long me = teacher.teacherId();
        String name = teacher.teacherName();
        Object[] s = studentOf(studentId);
        teacher.requireSection((Long) s[2]);
        boolean in = "IN".equalsIgnoreCase(b.direction());
        Map<String, String> e = new LinkedHashMap<>();
        String body = clip(b.body(), 5000);
        String subject = clip(b.subject(), 200);
        if (body == null) e.put("body", in ? "Write what the parent said." : "Write your message.");
        if (!in && subject == null) e.put("subject", "Required.");
        fail(e);
        if (subject == null) subject = "Parent reply";
        Long id = jdbc.queryForObject("insert into tch_messages (institution_id, kind, direction, sender_teacher_id, sender_label, recipient_teacher_id, student_id, subject, body) values (?, 'PARENT', ?, ?, ?, ?, ?, ?, ?) returning id", Long.class,
                inst(), in ? "IN" : "OUT", me, in ? "Parent of " + s[1] : name, in ? me : null, studentId, subject, body);
        if (in) markRead(me, "T", id);
        audit.record("PARENT_MESSAGE", "STUDENT", studentId, inst(), name + (in ? " logged a parent reply for " : " messaged the parent of ") + s[1]);
        return thread(studentId);
    }

    // ------------------------------------------------------------------ announcements

    @Transactional(readOnly = true)
    public List<Notice> notices(Long sectionId) {
        long me = teacher.teacherId();
        if (sectionId != null) teacher.requireSection(sectionId);
        List<Object> a = new ArrayList<>(List.of(inst(), me));
        String f = "";
        if (sectionId != null) { f = " and a.section_id = ?"; a.add(sectionId); }
        List<Notice> out = new ArrayList<>(jdbc.query("select a.id, a.title, a.body, a.status, a.audience, a.section_id, c.name || ' – ' || s.name, a.publish_date from school_announcements a"
                + " left join sections s on s.id = a.section_id left join school_classes c on c.id = s.school_class_id where a.institution_id = ? and a.teacher_id = ?" + f + " order by a.publish_date desc, a.id desc limit 100",
                (rs, n) -> new Notice(rs.getLong(1), rs.getString(2), toText(rs.getString(3)), rs.getString(4), rs.getString(5), (Long) rs.getObject(6), rs.getString(7), rs.getDate(8).toLocalDate().toString(), true, null), a.toArray()));
        if (sectionId == null) out.addAll(jdbc.query("select id, title, body, audience, publish_date, created_by from school_announcements where institution_id = ? and teacher_id is null and status = 'PUBLISHED' and publish_date <= ? and audience in ('EVERYONE', 'STAFF')"
                + " order by publish_date desc, id desc limit 30",
                (rs, n) -> new Notice(rs.getLong(1), rs.getString(2), toText(rs.getString(3)), "PUBLISHED", rs.getString(4), null, null, rs.getDate(5).toLocalDate().toString(), false, "School"), inst(), Date.valueOf(LocalDate.now(IST))));
        return out;
    }

    private Object[] checkNotice(NoticeBody b) {
        Map<String, String> e = new LinkedHashMap<>();
        String title = clip(b.title(), 200), body = clip(b.body(), 4000);
        if (b.sectionId() == null) e.put("sectionId", "Choose a class.");
        if (title == null) e.put("title", "Required.");
        if (body == null) e.put("body", "Write the announcement.");
        String st = b.status() == null || b.status().isBlank() ? "DRAFT" : b.status().trim().toUpperCase();
        if (!st.equals("DRAFT") && !st.equals("PUBLISHED")) e.put("status", "Choose Draft or Published.");
        fail(e);
        teacher.requireSection(b.sectionId());
        return new Object[] { title, toHtml(body), st };
    }

    public Map<String, Object> addNotice(NoticeBody b) {
        long me = teacher.teacherId();
        Object[] t = checkNotice(b);
        Long id = jdbc.queryForObject("insert into school_announcements (institution_id, title, body, audience, publish_date, status, created_by, section_id, teacher_id) values (?, ?, ?, 'PARENTS', ?, ?, ?, ?, ?) returning id", Long.class,
                inst(), t[0], t[1], Date.valueOf(LocalDate.now(IST)), t[2], current.principal().email(), b.sectionId(), me);
        audit.record("ANNOUNCEMENT_CREATED", "ANNOUNCEMENT", id, inst(), "Announcement \"" + t[0] + "\" created by " + teacher.teacherName() + " as " + ((String) t[2]).toLowerCase());
        return Map.of("id", id);
    }

    private void own(Long id, long me) {
        if (count("select count(*) from school_announcements where id = ? and institution_id = ? and teacher_id = ?", id, inst(), me) == 0) throw ApiException.notFound("Announcement");
    }

    public Map<String, Object> updateNotice(Long id, NoticeBody b) {
        long me = teacher.teacherId();
        own(id, me);
        Object[] t = checkNotice(b);
        jdbc.update("update school_announcements set title = ?, body = ?, status = ?, section_id = ?, publish_date = case when status = 'DRAFT' then ? else publish_date end, updated_at = now() where id = ?",
                t[0], t[1], t[2], b.sectionId(), Date.valueOf(LocalDate.now(IST)), id);
        audit.record("ANNOUNCEMENT_UPDATED", "ANNOUNCEMENT", id, inst(), "Announcement \"" + t[0] + "\" updated by " + teacher.teacherName());
        return Map.of("id", id);
    }

    public void deleteNotice(Long id) {
        long me = teacher.teacherId();
        own(id, me);
        jdbc.update("delete from school_announcements where id = ?", id);
        audit.record("ANNOUNCEMENT_DELETED", "ANNOUNCEMENT", id, inst(), "Announcement deleted by " + teacher.teacherName());
    }
}
