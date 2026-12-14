package com.centram.classzy.school.teacher;

import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.centram.classzy.audit.AuditService;
import com.centram.classzy.common.ApiException;
import com.centram.classzy.common.CurrentUser;
import com.centram.classzy.common.FieldErrorsException;
import com.centram.classzy.school.teacher.TchResDto.*;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Learning resources. A resource is a file (uploaded through the teacher file endpoint) or a web link, tied to a class and subject the
 * teacher really teaches. It is private to the teacher, shared with chosen colleagues (who get a message in their inbox), or placed in the school library.
 */
@Service
@Transactional
public class TchResService {
    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    static final Set<String> TYPES = Set.of("PDF", "DOC", "SHEET", "PPT", "IMAGE", "LINK");
    static final Set<String> VIS = Set.of("PRIVATE", "TEACHERS", "SCHOOL");

    private final JdbcTemplate jdbc;
    private final CurrentUser current;
    private final AuditService audit;
    private final TchService teacher;
    private final TchBankService bank;

    public TchResService(JdbcTemplate jdbc, CurrentUser current, AuditService audit, TchService teacher, TchBankService bank) {
        this.jdbc = jdbc; this.current = current; this.audit = audit; this.teacher = teacher; this.bank = bank;
    }

    private long inst() { return current.institutionId(); }
    private static String clip(String s, int max) { if (s == null) return null; String t = s.trim(); return t.isEmpty() ? null : (t.length() > max ? t.substring(0, max) : t); }
    private long count(String sql, Object... a) { Long n = jdbc.queryForObject(sql, Long.class, a); return n == null ? 0 : n; }
    private static void fail(Map<String, String> e) { if (!e.isEmpty()) throw new FieldErrorsException(e); }

    private static final String SEL = "select r.id, r.title, r.resource_type, r.file_id, f.file_name, r.link_url, r.section_id, c.name || ' – ' || s.name, r.subject_id, su.name, r.topic, r.visibility, r.description, r.teacher_name, r.created_at, r.teacher_id"
            + " from tch_resources r left join school_files f on f.id = r.file_id left join sections s on s.id = r.section_id left join school_classes c on c.id = s.school_class_id left join subjects su on su.id = r.subject_id";

    private Row row(java.sql.ResultSet rs, long me) throws java.sql.SQLException {
        Long by = (Long) rs.getObject(16);
        return new Row(rs.getLong(1), rs.getString(2), rs.getString(3), (Long) rs.getObject(4), rs.getString(5), rs.getString(6), (Long) rs.getObject(7), rs.getString(8), (Long) rs.getObject(9), rs.getString(10), rs.getString(11),
                rs.getString(12), rs.getString(13), rs.getString(14), rs.getTimestamp(15).toInstant().atZone(IST).toLocalDate().toString(), by != null && by == me, new ArrayList<>(), new ArrayList<>());
    }

    private List<Row> run(String where, List<Object> args, String order, boolean withShares) {
        long me = teacher.teacherId();
        List<Row> rows = jdbc.query(SEL + " where r.institution_id = ? " + where + " " + order + " limit 300", (rs, n) -> row(rs, me), args.toArray());
        if (withShares && !rows.isEmpty()) {
            Map<Long, Row> by = new HashMap<>();
            StringBuilder in = new StringBuilder();
            List<Object> a = new ArrayList<>();
            for (Row r : rows) if (r.mine() && "TEACHERS".equals(r.visibility())) { by.put(r.id(), r); in.append(in.length() == 0 ? "?" : ",?"); a.add(r.id()); }
            if (!by.isEmpty()) jdbc.query("select x.resource_id, x.teacher_id, t.full_name from tch_resource_shares x join teachers t on t.id = x.teacher_id where x.resource_id in (" + in + ") order by t.full_name",
                    (rs) -> { Row r = by.get(rs.getLong(1)); r.shareIds().add(rs.getLong(2)); r.sharedWith().add(rs.getString(3)); }, a.toArray());
        }
        return rows;
    }

    private static void filters(StringBuilder w, List<Object> a, String q, Long sectionId, Long subjectId, String type) {
        if (q != null && !q.isBlank()) { w.append(" and (lower(r.title) like ? or lower(coalesce(r.topic, '')) like ?)"); String k = "%" + q.trim().toLowerCase() + "%"; a.add(k); a.add(k); }
        if (sectionId != null) { w.append(" and r.section_id = ?"); a.add(sectionId); }
        if (subjectId != null) { w.append(" and r.subject_id = ?"); a.add(subjectId); }
        if (type != null && !type.isBlank()) { w.append(" and r.resource_type = ?"); a.add(type.trim().toUpperCase()); }
    }

    @Transactional(readOnly = true)
    public List<Row> mine(String q, Long sectionId, Long subjectId, String type) {
        long me = teacher.teacherId();
        StringBuilder w = new StringBuilder(" and r.teacher_id = ?");
        List<Object> a = new ArrayList<>(List.of(inst(), me));
        filters(w, a, q, sectionId, subjectId, type);
        return run(w.toString(), a, "order by r.created_at desc, r.id desc", true);
    }

    @Transactional(readOnly = true)
    public List<Row> library(String q, Long subjectId, String type) {
        teacher.teacherId();
        StringBuilder w = new StringBuilder(" and r.visibility = 'SCHOOL'");
        List<Object> a = new ArrayList<>(List.of(inst()));
        filters(w, a, q, null, subjectId, type);
        return run(w.toString(), a, "order by r.created_at desc, r.id desc", false);
    }

    @Transactional(readOnly = true)
    public List<Row> shared(Long byTeacherId) {
        long me = teacher.teacherId();
        StringBuilder w = new StringBuilder(" and r.visibility = 'TEACHERS' and exists (select 1 from tch_resource_shares x where x.resource_id = r.id and x.teacher_id = ?)");
        List<Object> a = new ArrayList<>(List.of(inst(), me));
        if (byTeacherId != null) { w.append(" and r.teacher_id = ?"); a.add(byTeacherId); }
        return run(w.toString(), a, "order by r.created_at desc, r.id desc", false);
    }

    /** Everything this teacher can open for one class and subject: their own, the school library and what colleagues shared. */
    @Transactional(readOnly = true)
    public List<Row> forSubject(Long sectionId, Long subjectId) {
        long me = teacher.teacherId();
        teacher.requirePair(sectionId, subjectId);
        String w = " and r.section_id = ? and r.subject_id = ? and (r.teacher_id = ? or r.visibility = 'SCHOOL' or (r.visibility = 'TEACHERS' and exists (select 1 from tch_resource_shares x where x.resource_id = r.id and x.teacher_id = ?)))";
        return run(w, new ArrayList<>(List.of(inst(), sectionId, subjectId, me, me)), "order by r.topic nulls last, r.created_at desc, r.id desc", false);
    }

    private List<Long> check(Body b, long me, Map<String, String> e) {
        if (b == null) throw ApiException.badRequest("Fill in the resource details.");
        if (clip(b.title(), 200) == null) e.put("title", "Enter a title.");
        if (b.sectionId() == null) e.put("sectionId", "Choose a class.");
        if (b.subjectId() == null) e.put("subjectId", "Choose a subject.");
        if (b.sectionId() != null && b.subjectId() != null) teacher.requirePair(b.sectionId(), b.subjectId());
        String type = b.type() == null ? "" : b.type().trim().toUpperCase();
        if (!TYPES.contains(type)) e.put("type", "Choose a resource type.");
        String vis = b.visibility() == null ? "" : b.visibility().trim().toUpperCase();
        if (!VIS.contains(vis)) e.put("visibility", "Choose who can see it.");
        List<Long> ids = new ArrayList<>();
        if ("TEACHERS".equals(vis)) {
            if (b.shareWith() != null) for (Long id : b.shareWith()) if (id != null && id != me && !ids.contains(id)) ids.add(id);
            if (ids.isEmpty()) e.put("shareWith", "Choose at least one teacher.");
            else for (Long id : ids) if (count("select count(*) from teachers where id = ? and institution_id = ? and active", id, inst()) == 0) { e.put("shareWith", "One of the chosen teachers isn't available."); break; }
        }
        return ids;
    }

    private void source(Body b, String type, Map<String, String> e) {
        if ("LINK".equals(type)) {
            String u = clip(b.linkUrl(), 500);
            if (u == null || !(u.startsWith("https://") || u.startsWith("http://")) || u.contains(" ")) e.put("linkUrl", "Enter a web address starting with http:// or https://.");
        } else if (b.fileId() == null) e.put("fileId", "Choose a file.");
    }

    public Row create(Body b) {
        long me = teacher.teacherId();
        String name = teacher.teacherName();
        Map<String, String> e = new HashMap<>();
        List<Long> ids = check(b, me, e);
        String type = b.type() == null ? "" : b.type().trim().toUpperCase();
        source(b, type, e);
        fail(e);
        Long file = null;
        if (!"LINK".equals(type)) { bank.fileOrNull(b.fileId()); file = b.fileId(); }
        String vis = b.visibility().trim().toUpperCase();
        Long id = jdbc.queryForObject("insert into tch_resources (institution_id, teacher_id, teacher_name, title, section_id, subject_id, topic, resource_type, visibility, description, file_id, link_url) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) returning id", Long.class,
                inst(), me, name, clip(b.title(), 200), b.sectionId(), b.subjectId(), clip(b.topic(), 120), type, vis, clip(b.description(), 1000), file, "LINK".equals(type) ? clip(b.linkUrl(), 500) : null);
        share(id, me, name, clip(b.title(), 200), file, ids);
        audit.record("RESOURCE_ADDED", "RESOURCE", id, inst(), name + " added the resource \"" + clip(b.title(), 200) + "\" (" + vis.toLowerCase().replace("teachers", "shared with teachers") + ")");
        return one(id);
    }

    public Row update(Long id, Body b) {
        long me = teacher.teacherId();
        String name = teacher.teacherName();
        Object[] cur = own(id, me);
        Map<String, String> e = new HashMap<>();
        List<Long> ids = check(b, me, e);
        fail(e);
        String vis = b.visibility().trim().toUpperCase();
        String newType = b.type().trim().toUpperCase();
        if ("LINK".equals(cur[0])) newType = "LINK"; else if ("LINK".equals(newType)) newType = (String) cur[0];
        jdbc.update("update tch_resources set title = ?, section_id = ?, subject_id = ?, topic = ?, resource_type = ?, visibility = ?, description = ? where id = ? and institution_id = ?",
                clip(b.title(), 200), b.sectionId(), b.subjectId(), clip(b.topic(), 120), newType, vis, clip(b.description(), 1000), id, inst());
        share(id, me, name, clip(b.title(), 200), (Long) cur[1], ids);
        return one(id);
    }

    /** [resource_type, file_id] of a resource the caller owns. */
    private Object[] own(Long id, long me) {
        List<Object[]> r = jdbc.query("select resource_type, file_id, teacher_id from tch_resources where id = ? and institution_id = ?", (rs, n) -> new Object[] { rs.getString(1), (Long) rs.getObject(2), (Long) rs.getObject(3) }, id, inst());
        if (r.isEmpty()) throw ApiException.notFound("Resource");
        if (r.get(0)[2] == null || (Long) r.get(0)[2] != me) throw ApiException.conflict("Only the teacher who added this resource can change it.");
        return r.get(0);
    }

    /** Sets the colleagues a resource is shared with; anyone newly added gets a message in their inbox with the file attached. */
    private void share(Long id, long me, String name, String title, Long file, List<Long> ids) {
        List<Long> before = jdbc.query("select teacher_id from tch_resource_shares where resource_id = ?", (rs, n) -> rs.getLong(1), id);
        jdbc.update("delete from tch_resource_shares where resource_id = ?", id);
        boolean teachers = "TEACHERS".equals(jdbc.queryForObject("select visibility from tch_resources where id = ?", String.class, id));
        if (!teachers) return;
        for (Long t : ids) {
            jdbc.update("insert into tch_resource_shares (resource_id, teacher_id) values (?, ?)", id, t);
            if (!before.contains(t))
                jdbc.update("insert into tch_messages (institution_id, kind, direction, sender_teacher_id, sender_label, recipient_teacher_id, subject, body, file_id) values (?, 'TEACHER', 'OUT', ?, ?, ?, ?, ?, ?)",
                        inst(), me, name, t, "Resource shared: " + title, name + " shared the learning resource \"" + title + "\" with you. Find it under Learning Resources > Shared with Me.", file);
        }
    }

    private Row one(Long id) {
        List<Row> r = run(" and r.id = ?", new ArrayList<>(List.of(inst(), id)), "", true);
        if (r.isEmpty()) throw ApiException.notFound("Resource");
        return r.get(0);
    }

    public void delete(Long id) {
        long me = teacher.teacherId();
        own(id, me);
        jdbc.update("delete from tch_resources where id = ? and institution_id = ?", id, inst());
    }
}
