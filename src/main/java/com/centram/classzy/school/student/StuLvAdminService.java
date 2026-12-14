package com.centram.classzy.school.student;

import java.sql.Date;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.centram.classzy.audit.AuditService;
import com.centram.classzy.common.ApiException;
import com.centram.classzy.common.CurrentUser;
import com.centram.classzy.common.FieldErrorsException;
import com.centram.classzy.school.attend.AttnService;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** School office side of the student Leave Application: allowances, rules, and deciding requests with a remark the parent can read. */
@Service
@Transactional
class StuLvAdminService {
    record TypeRow(String code, String label, int days, Integer docAfter, String notes) {}
    record Settings(int advanceDays, int maxDays, int backdateDays, String guidelines) {}
    record Policy(List<TypeRow> types, Settings settings) {}
    record PolicyBody(List<TypeRow> types, Settings settings) {}
    record Req(long id, long studentId, String student, String admissionNo, String classLabel, String type, String typeLabel, String from, String to, int days, String reason, String status, String note, String appliedOn, Long docId, String docName) {}
    record DecideBody(String action, String note) {}

    private final JdbcTemplate jdbc;
    private final CurrentUser current;
    private final AuditService audit;
    private final AttnService attn;

    StuLvAdminService(JdbcTemplate jdbc, CurrentUser current, AuditService audit, AttnService attn) { this.jdbc = jdbc; this.current = current; this.audit = audit; this.attn = attn; }
    private long inst() { return current.institutionId(); }

    @Transactional(readOnly = true)
    Policy policy() {
        Map<String, TypeRow> m = new LinkedHashMap<>();
        for (Object[] t : StuLvService.TYPES) m.put((String) t[0], new TypeRow((String) t[0], (String) t[1], (Integer) t[2], (Integer) t[3], (String) t[4]));
        jdbc.query("select leave_type, days_per_year, doc_after_days, notes from sleave_policy where institution_id = ?", (rs) -> {
            TypeRow d = m.get(rs.getString(1));
            if (d != null) m.put(d.code(), new TypeRow(d.code(), d.label(), rs.getInt(2), (Integer) rs.getObject(3), rs.getString(4) == null ? d.notes() : rs.getString(4)));
        }, inst());
        List<Settings> s = jdbc.query("select advance_days, max_days, backdate_days, guidelines from sleave_settings where institution_id = ?", (rs, n) -> new Settings(rs.getInt(1), rs.getInt(2), rs.getInt(3), rs.getString(4)), inst());
        return new Policy(new ArrayList<>(m.values()), s.isEmpty() ? new Settings(0, 15, 7, null) : s.get(0));
    }

    Policy save(PolicyBody b) {
        Map<String, String> e = new LinkedHashMap<>();
        if (b == null || b.settings() == null || b.types() == null) throw ApiException.badRequest("Nothing to save.");
        Settings s = b.settings();
        if (s.advanceDays() < 0 || s.advanceDays() > 30) e.put("advanceDays", "Use 0 to 30 days.");
        if (s.maxDays() < 1 || s.maxDays() > 60) e.put("maxDays", "Use 1 to 60 days.");
        if (s.backdateDays() < 0 || s.backdateDays() > 30) e.put("backdateDays", "Use 0 to 30 days.");
        if (s.guidelines() != null && s.guidelines().length() > 1000) e.put("guidelines", "At most 1000 characters.");
        for (TypeRow t : b.types()) {
            if (StuLvService.TYPES.stream().noneMatch((x) -> x[0].equals(t.code()))) { e.put("types", "Unknown leave type."); continue; }
            if (t.days() < 0 || t.days() > 366) e.put("days_" + t.code(), "Use 0 to 366 days.");
            if (t.docAfter() != null && (t.docAfter() < 0 || t.docAfter() > 60)) e.put("doc_" + t.code(), "Use 0 to 60 days, or leave empty.");
            if (t.notes() != null && t.notes().length() > 300) e.put("notes_" + t.code(), "At most 300 characters.");
        }
        if (!e.isEmpty()) throw new FieldErrorsException(e);
        for (TypeRow t : b.types()) jdbc.update("insert into sleave_policy (institution_id, leave_type, days_per_year, doc_after_days, notes) values (?, ?, ?, ?, ?) on conflict (institution_id, leave_type) do update set days_per_year = excluded.days_per_year, doc_after_days = excluded.doc_after_days, notes = excluded.notes",
                inst(), t.code(), t.days(), t.docAfter(), t.notes() == null || t.notes().isBlank() ? null : t.notes().trim());
        jdbc.update("insert into sleave_settings (institution_id, advance_days, max_days, backdate_days, guidelines, updated_at) values (?, ?, ?, ?, ?, now()) on conflict (institution_id) do update set advance_days = excluded.advance_days, max_days = excluded.max_days, backdate_days = excluded.backdate_days, guidelines = excluded.guidelines, updated_at = now()",
                inst(), s.advanceDays(), s.maxDays(), s.backdateDays(), s.guidelines() == null || s.guidelines().isBlank() ? null : s.guidelines().trim());
        audit.record("STUDENT_LEAVE_POLICY_SAVED", "LEAVE_POLICY", inst(), inst(), "Student leave allowances and rules updated");
        return policy();
    }

    @Transactional(readOnly = true)
    List<Req> requests(String status, String q) {
        StringBuilder w = new StringBuilder("where l.institution_id = ?"); List<Object> a = new ArrayList<>(List.of(inst()));
        if (status != null && !status.isBlank() && !status.equals("ALL")) { w.append(" and l.status = ?"); a.add(status.trim().toUpperCase(Locale.ROOT)); }
        if (q != null && !q.isBlank()) { w.append(" and (lower(s.full_name) like ? or lower(s.admission_no) like ?)"); String p = "%" + q.trim().toLowerCase(Locale.ROOT).replace("%", "").replace("_", "") + "%"; a.add(p); a.add(p); }
        return jdbc.query("select l.id, s.id, s.full_name, s.admission_no, coalesce(c.name || ' - ' || sc.name, ''), l.leave_type, l.from_date, l.to_date, l.reason, l.status, l.decision_note, l.created_at, d.id, d.file_name"
                + " from school_att_leaves l join students s on s.id = l.student_id left join school_classes c on c.id = s.school_class_id left join sections sc on sc.id = s.section_id left join lateral (select id, file_name from sleave_docs where leave_id = l.id order by id limit 1) d on true " + w
                + " order by (l.status = 'PENDING') desc, l.from_date desc, l.id desc limit 200",
                (rs, n) -> { Date f = rs.getDate(7), t = rs.getDate(8); String code = rs.getString(6);
                    return new Req(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getString(4), rs.getString(5), code, StuLvService.TYPES.stream().filter((x) -> x[0].equals(code)).map((x) -> (String) x[1]).findFirst().orElse(code), f.toString(), t.toString(),
                            (int) ChronoUnit.DAYS.between(f.toLocalDate(), t.toLocalDate()) + 1, rs.getString(9), rs.getString(10), rs.getString(11), rs.getTimestamp(12) == null ? null : rs.getTimestamp(12).toInstant().toString(), (Long) rs.getObject(13), rs.getString(14)); }, a.toArray());
    }

    /** Uses the same approval the Attendance screen uses (so On Leave marks are written), then stores the remark. */
    Map<String, Object> decide(Long id, DecideBody b) {
        String act = b == null || b.action() == null ? "" : b.action().trim().toUpperCase(Locale.ROOT);
        if (!act.equals("APPROVE") && !act.equals("REJECT")) throw ApiException.badRequest("Choose Approve or Reject.");
        String note = b.note() == null ? null : b.note().trim();
        if (note != null && note.length() > 500) throw ApiException.badRequest("The remark can be at most 500 characters.");
        if (act.equals("REJECT") && (note == null || note.isEmpty())) throw new FieldErrorsException(Map.of("note", "Tell the parent why the request is being rejected."));
        attn.decide(id, act);
        jdbc.update("update school_att_leaves set decision_note = ? where id = ? and institution_id = ?", note == null || note.isEmpty() ? null : note, id, inst());
        return Map.of("id", id);
    }

    @Transactional(readOnly = true)
    Object[] doc(Long docId) {
        List<Object[]> r = jdbc.query("select file_name, content_type, data from sleave_docs where id = ? and institution_id = ?", (rs, n) -> new Object[] { rs.getString(1), rs.getString(2), rs.getBytes(3) }, docId, inst());
        if (r.isEmpty()) throw ApiException.notFound("File");
        return r.get(0);
    }
}
