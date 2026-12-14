package com.centram.classzy.school.teacher;

import java.sql.Date;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.centram.classzy.audit.AuditService;
import com.centram.classzy.common.ApiException;
import com.centram.classzy.common.CurrentUser;
import com.centram.classzy.common.FieldErrorsException;
import com.centram.classzy.school.teacher.TchAnnDto.*;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Teacher announcements. Shares the school_announcements table with School Admin &gt; Communication, so what a teacher publishes shows up there too.
 * A teacher posts to the parents / students of one of their own classes. Scheduled = published with a future publish date (readers only see it once the date arrives).
 */
@Service
@Transactional
public class TchAnnService {
    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    static final List<Opt> CATEGORIES = List.of(new Opt("GENERAL", "General"), new Opt("ACADEMIC", "Academic"), new Opt("EXAM", "Exams"), new Opt("HOMEWORK", "Homework"),
            new Opt("EVENT", "Events"), new Opt("HOLIDAY", "Holiday"), new Opt("REMINDER", "Reminder"));
    static final List<Opt> TARGETS = List.of(new Opt("PARENTS", "Parents of the class"), new Opt("STUDENTS", "Students of the class"), new Opt("BOTH", "Parents and students"));
    private static final Set<String> ACTIONS = Set.of("DRAFT", "SCHEDULE", "PUBLISH");

    private final JdbcTemplate jdbc;
    private final CurrentUser current;
    private final AuditService audit;
    private final TchService teacher;
    private final TchBankService bank;

    public TchAnnService(JdbcTemplate jdbc, CurrentUser current, AuditService audit, TchService teacher, TchBankService bank) {
        this.jdbc = jdbc; this.current = current; this.audit = audit; this.teacher = teacher; this.bank = bank;
    }

    private long inst() { return current.institutionId(); }
    private static LocalDate today() { return LocalDate.now(IST); }
    private static String clip(String s, int max) { if (s == null) return null; String t = s.trim(); return t.isEmpty() ? null : (t.length() > max ? t.substring(0, max) : t); }
    private long count(String sql, Object... a) { Long n = jdbc.queryForObject(sql, Long.class, a); return n == null ? 0 : n; }
    private static void fail(Map<String, String> e) { if (!e.isEmpty()) throw new FieldErrorsException(e); }
    private static boolean has(List<Opt> l, String c) { return l.stream().anyMatch(o -> o.code().equals(c)); }

    static String toHtml(String t) { return t.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\r\n", "\n").replace("\n", "<br>"); }
    static String toText(String h) {
        if (h == null) return "";
        return h.replaceAll("(?i)<br\\s*/?>", "\n").replaceAll("(?i)</p>", "\n").replaceAll("<[^>]+>", "").replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&").trim();
    }

    private String sectionIn(List<Object> args) {
        StringBuilder in = new StringBuilder("0");
        for (TchDto.SecOpt s : teacher.mySections()) { in.append(",?"); args.add(s.sectionId()); }
        return in.toString();
    }

    private static final String SEL = "select a.id, a.title, a.category, a.target, a.audience, a.section_id, c.name || ' – ' || s.name, a.publish_date,"
            + " case when a.status = 'DRAFT' then 'DRAFT' when a.publish_date > ? then 'SCHEDULED' else 'PUBLISHED' end, coalesce(t.full_name, a.created_by, 'School'), a.teacher_id,"
            + " (r.announcement_id is null), a.file_id, f.file_name, a.updated_at"
            + " from school_announcements a left join sections s on s.id = a.section_id left join school_classes c on c.id = s.school_class_id left join teachers t on t.id = a.teacher_id"
            + " left join school_files f on f.id = a.file_id left join tch_ann_reads r on r.announcement_id = a.id and r.teacher_id = ?";

    private Row row(java.sql.ResultSet rs, long me) throws java.sql.SQLException {
        Long by = (Long) rs.getObject(11);
        boolean mine = by != null && by == me;
        String label;
        if (by == null) label = "STAFF".equals(rs.getString(5)) ? "Staff" : "School-wide";
        else {
            String tg = rs.getString(4);
            String who = "STUDENTS".equals(tg) ? "Students" : "BOTH".equals(tg) ? "Parents & students" : "Parents";
            label = (rs.getString(7) == null ? "Class" : rs.getString(7)) + " · " + who;
        }
        String status = rs.getString(9);
        return new Row(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), label, (Long) rs.getObject(6), rs.getDate(8).toLocalDate().toString(), status, rs.getString(10), mine,
                !mine && "PUBLISHED".equals(status) && rs.getBoolean(12), (Long) rs.getObject(13), rs.getString(14), rs.getTimestamp(15).toInstant().atZone(IST).toLocalDate().toString());
    }

    @Transactional(readOnly = true)
    public Options options() {
        return new Options(CATEGORIES, TARGETS, teacher.mySections(), alerts().announcements());
    }

    @Transactional(readOnly = true)
    public List<Row> list(String tab, String audience, String category, Long sectionId, String status, String q) {
        long me = teacher.teacherId();
        String t = tab == null ? "ALL" : tab.trim().toUpperCase();
        if (!Set.of("ALL", "MINE", "DRAFTS").contains(t)) throw ApiException.badRequest("Unknown tab.");
        List<Object> a = new ArrayList<>(List.of(Date.valueOf(today()), me, inst()));
        StringBuilder w = new StringBuilder(" where a.institution_id = ?");
        if (t.equals("ALL")) {
            // live-date cut-off, me (teacher_id = ?), then the ids of my sections
            a.add(Date.valueOf(today())); a.add(me);
            List<Object> secArgs = new ArrayList<>();
            String secs = sectionIn(secArgs);
            a.addAll(secArgs);
            w.append(" and a.status = 'PUBLISHED' and a.publish_date <= ? and ((a.teacher_id is null and a.audience in ('EVERYONE', 'STAFF')) or a.teacher_id = ? or (a.teacher_id is not null and a.section_id in (").append(secs).append(")))");
            if ("SCHOOL".equalsIgnoreCase(audience)) w.append(" and a.teacher_id is null");
            else if ("CLASS".equalsIgnoreCase(audience)) w.append(" and a.teacher_id is not null");
        } else {
            a.add(me);
            w.append(" and a.teacher_id = ?");
            if (t.equals("DRAFTS")) w.append(" and a.status = 'DRAFT'");
            else {
                w.append(" and a.status = 'PUBLISHED'");
                if ("PUBLISHED".equalsIgnoreCase(status)) { w.append(" and a.publish_date <= ?"); a.add(Date.valueOf(today())); }
                else if ("SCHEDULED".equalsIgnoreCase(status)) { w.append(" and a.publish_date > ?"); a.add(Date.valueOf(today())); }
            }
            if (sectionId != null) { teacher.requireSection(sectionId); w.append(" and a.section_id = ?"); a.add(sectionId); }
        }
        if (category != null && !category.isBlank()) { w.append(" and a.category = ?"); a.add(category.trim().toUpperCase()); }
        String needle = clip(q, 100);
        if (needle != null) { w.append(" and (lower(a.title) like ? or lower(a.body) like ?)"); String l = "%" + needle.toLowerCase() + "%"; a.add(l); a.add(l); }
        String order = t.equals("DRAFTS") ? " order by a.updated_at desc, a.id desc" : " order by a.publish_date desc, a.id desc";
        return jdbc.query(SEL + w + order + " limit 200", (rs, n) -> row(rs, me), a.toArray());
    }

    @Transactional
    public Detail detail(Long id) {
        long me = teacher.teacherId();
        List<Object> a = new ArrayList<>(List.of(Date.valueOf(today()), me, inst(), id));
        List<Object[]> r = jdbc.query(SEL.replace("a.updated_at", "a.updated_at, a.body") + " where a.institution_id = ? and a.id = ? and (a.teacher_id is not null or a.audience in ('EVERYONE', 'STAFF'))",
                (rs, n) -> new Object[] { row(rs, me), rs.getString(16) }, a.toArray());
        if (r.isEmpty()) throw ApiException.notFound("Announcement");
        Row row = (Row) r.get(0)[0];
        if (!row.mine() && !"PUBLISHED".equals(row.status())) throw ApiException.notFound("Announcement");
        if (!row.mine()) {
            boolean ok = row.sectionId() == null || teacher.mySections().stream().anyMatch(s -> s.sectionId() == row.sectionId());
            if (!ok) throw ApiException.notFound("Announcement");
            jdbc.update("insert into tch_ann_reads (teacher_id, announcement_id) values (?, ?) on conflict do nothing", me, id);
        }
        return new Detail(row, toText((String) r.get(0)[1]));
    }

    private record Checked(String title, String category, String target, String body, LocalDate date, String status, Long file) {}

    private Checked check(Body b) {
        Map<String, String> e = new LinkedHashMap<>();
        String title = clip(b.title(), 200), body = clip(b.body(), 4000);
        String cat = b.category() == null ? "" : b.category().trim().toUpperCase();
        String tg = b.target() == null ? "" : b.target().trim().toUpperCase();
        String action = b.action() == null ? "" : b.action().trim().toUpperCase();
        if (title == null) e.put("title", "Required.");
        if (!has(CATEGORIES, cat)) e.put("category", "Choose a category.");
        if (!has(TARGETS, tg)) e.put("target", "Choose who it is for.");
        if (b.sectionId() == null) e.put("sectionId", "Choose a class.");
        if (body == null) e.put("body", "Write the announcement.");
        if (!ACTIONS.contains(action)) e.put("action", "Choose Save Draft, Schedule or Publish Now.");
        LocalDate date = today();
        if (action.equals("SCHEDULE") || (action.equals("DRAFT") && b.publishDate() != null && !b.publishDate().isBlank())) {
            try {
                LocalDate d = LocalDate.parse(b.publishDate() == null ? "" : b.publishDate().trim());
                if (action.equals("SCHEDULE") && !d.isAfter(today())) e.put("publishDate", "Pick a date after today, or use Publish Now.");
                else if (d.isAfter(today().plusYears(1))) e.put("publishDate", "Pick a date within the next year.");
                else if (d.isBefore(today())) { if (action.equals("SCHEDULE")) e.put("publishDate", "Pick a future date."); }
                else date = d;
            } catch (DateTimeParseException x) { e.put("publishDate", action.equals("SCHEDULE") ? "Pick the date to publish on." : "Enter a valid date."); }
        }
        fail(e);
        teacher.requireSection(b.sectionId());
        Long file = b.fileId() == null ? null : bank.fileOrNull(b.fileId());
        String status = action.equals("DRAFT") ? "DRAFT" : "PUBLISHED";
        return new Checked(title, cat, tg, toHtml(body), action.equals("PUBLISH") ? today() : date, status, file);
    }

    public Map<String, Object> create(Body b) {
        long me = teacher.teacherId();
        Checked c = check(b);
        Long id = jdbc.queryForObject("insert into school_announcements (institution_id, title, body, audience, publish_date, status, created_by, section_id, teacher_id, category, target, file_id)"
                + " values (?, ?, ?, 'PARENTS', ?, ?, ?, ?, ?, ?, ?, ?) returning id", Long.class,
                inst(), c.title(), c.body(), Date.valueOf(c.date()), c.status(), current.principal().email(), b.sectionId(), me, c.category(), c.target(), c.file());
        audit.record("ANNOUNCEMENT_CREATED", "ANNOUNCEMENT", id, inst(), "Announcement \"" + c.title() + "\" " + verb(c) + " by " + teacher.teacherName());
        return Map.of("id", id);
    }

    private static String verb(Checked c) { return c.status().equals("DRAFT") ? "saved as a draft" : c.date().isAfter(today()) ? "scheduled for " + c.date() : "published"; }

    private Object[] own(Long id, long me) {
        List<Object[]> r = jdbc.query("select status, publish_date from school_announcements where id = ? and institution_id = ? and teacher_id = ?",
                (rs, n) -> new Object[] { rs.getString(1), rs.getDate(2).toLocalDate() }, id, inst(), me);
        if (r.isEmpty()) throw ApiException.notFound("Announcement");
        return r.get(0);
    }

    public Map<String, Object> update(Long id, Body b) {
        long me = teacher.teacherId();
        Object[] cur = own(id, me);
        if ("PUBLISHED".equals(cur[0]) && !((LocalDate) cur[1]).isAfter(today())) throw ApiException.conflict("A published announcement can't be edited. Delete it and post a new one.");
        Checked c = check(b);
        jdbc.update("update school_announcements set title = ?, body = ?, status = ?, section_id = ?, publish_date = ?, category = ?, target = ?, file_id = ?, updated_at = now() where id = ?",
                c.title(), c.body(), c.status(), b.sectionId(), Date.valueOf(c.date()), c.category(), c.target(), c.file(), id);
        audit.record("ANNOUNCEMENT_UPDATED", "ANNOUNCEMENT", id, inst(), "Announcement \"" + c.title() + "\" " + verb(c) + " by " + teacher.teacherName());
        return Map.of("id", id);
    }

    public void delete(Long id) {
        long me = teacher.teacherId();
        own(id, me);
        jdbc.update("delete from school_announcements where id = ?", id);
        audit.record("ANNOUNCEMENT_DELETED", "ANNOUNCEMENT", id, inst(), "Announcement deleted by " + teacher.teacherName());
    }

    /** What the bell shows: announcements not yet opened and parent meetings today / tomorrow or waiting for an answer. Each follows the teacher's in-app switch in Settings. */
    @Transactional(readOnly = true)
    public Alerts alerts() {
        long me = teacher.teacherId();
        List<Boolean> p = jdbc.query("select n_announce_app from school_teacher_prefs where teacher_id = ?", (rs, n) -> rs.getBoolean(1), me);
        boolean annOn = p.isEmpty() || p.get(0);
        List<Boolean> p2 = jdbc.query("select n_meet_app from school_teacher_prefs where teacher_id = ?", (rs, n) -> rs.getBoolean(1), me);
        boolean meetOn = p2.isEmpty() || p2.get(0);
        int ann = 0, meet = 0;
        if (annOn) {
            List<Object> a = new ArrayList<>(List.of(inst(), Date.valueOf(today()), me));
            String secs = sectionIn(a);
            a.add(me); a.add(Date.valueOf(today().minusDays(30)));
            ann = (int) count("select count(*) from school_announcements a where a.institution_id = ? and a.status = 'PUBLISHED' and a.publish_date <= ? and a.teacher_id is distinct from ?"
                    + " and ((a.teacher_id is null and a.audience in ('EVERYONE', 'STAFF')) or (a.teacher_id is not null and a.section_id in (" + secs + ")))"
                    + " and not exists (select 1 from tch_ann_reads r where r.announcement_id = a.id and r.teacher_id = ?) and a.publish_date >= ?", a.toArray());
        }
        if (meetOn) meet = (int) count("select count(*) from tch_meetings where institution_id = ? and teacher_id = ? and ((status = 'SCHEDULED' and meeting_date between ? and ?) or status = 'REQUESTED')",
                inst(), me, Date.valueOf(today()), Date.valueOf(today().plusDays(1)));
        return new Alerts(ann, meet, ann + meet);
    }
}
