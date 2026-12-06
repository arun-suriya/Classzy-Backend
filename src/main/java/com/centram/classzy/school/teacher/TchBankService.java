package com.centram.classzy.school.teacher;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.centram.classzy.audit.AuditService;
import com.centram.classzy.common.ApiException;
import com.centram.classzy.common.CurrentUser;
import com.centram.classzy.common.FieldErrorsException;
import com.centram.classzy.school.teacher.TchStudioDto.*;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

/** A teacher's question bank, and the files they attach to homework, assignments and tests. */
@Service
@Transactional
public class TchBankService {
    static final long MAX_FILE = 5L * 1024 * 1024;
    private static final Set<String> TYPES = Set.of("application/pdf", "image/png", "image/jpeg", "text/plain", "application/msword",
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document", "application/vnd.ms-excel",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "application/vnd.ms-powerpoint",
            "application/vnd.openxmlformats-officedocument.presentationml.presentation");
    private static final Set<String> EXT = Set.of("pdf", "png", "jpg", "jpeg", "txt", "doc", "docx", "xls", "xlsx", "ppt", "pptx");

    private final JdbcTemplate jdbc;
    private final CurrentUser current;
    private final AuditService audit;
    private final TchService teacher;

    public TchBankService(JdbcTemplate jdbc, CurrentUser current, AuditService audit, TchService teacher) {
        this.jdbc = jdbc; this.current = current; this.audit = audit; this.teacher = teacher;
    }

    private long inst() { return current.institutionId(); }
    private static String clip(String s, int max) { if (s == null) return null; String t = s.trim(); return t.isEmpty() ? null : (t.length() > max ? t.substring(0, max) : t); }

    // ------------------------------------------------------------------ files

    public FileInfo upload(MultipartFile file) {
        teacher.teacherId();
        if (file == null || file.isEmpty()) throw ApiException.badRequest("Choose a file to attach.");
        if (file.getSize() > MAX_FILE) throw ApiException.badRequest("A file can be up to 5 MB.");
        String name = clip(file.getOriginalFilename(), 200);
        if (name == null) name = "attachment";
        name = name.replace("\\", "/");
        name = name.substring(name.lastIndexOf('/') + 1);
        String ext = name.contains(".") ? name.substring(name.lastIndexOf('.') + 1).toLowerCase() : "";
        String ct = file.getContentType() == null ? "" : file.getContentType().toLowerCase();
        if (ct.equals("image/jpg")) ct = "image/jpeg";
        if (!EXT.contains(ext) || !(TYPES.contains(ct) || ct.equals("application/octet-stream"))) throw ApiException.badRequest("Use a PDF, Word, Excel, PowerPoint, text, PNG or JPG file.");
        if (ct.equals("application/octet-stream")) ct = ext.equals("pdf") ? "application/pdf" : "application/octet-stream";
        byte[] data;
        try { data = file.getBytes(); } catch (IOException e) { throw ApiException.badRequest("That file couldn't be read."); }
        Long id = jdbc.queryForObject("insert into school_files (institution_id, file_name, content_type, size_bytes, data, uploaded_by) values (?, ?, ?, ?, ?, ?) returning id", Long.class,
                inst(), name, ct, (long) data.length, data, current.principal().email());
        return new FileInfo(id, name, data.length);
    }

    @Transactional(readOnly = true)
    public Object[] download(Long id) {
        teacher.teacherId();
        List<Object[]> r = jdbc.query("select file_name, content_type, data from school_files where id = ? and institution_id = ?", (rs, n) -> new Object[] { rs.getString(1), rs.getString(2), rs.getBytes(3) }, id, inst());
        if (r.isEmpty()) throw ApiException.notFound("File");
        return r.get(0);
    }

    /** Fails unless the file belongs to this school. Null means "no file". */
    long fileOrNull(Long fileId) {
        if (fileId == null) return 0;
        Integer n = jdbc.queryForObject("select count(*) from school_files where id = ? and institution_id = ?", Integer.class, fileId, inst());
        if (n == null || n == 0) throw ApiException.badRequest("That attachment is no longer available. Attach it again.");
        return fileId;
    }

    // ------------------------------------------------------------------ attachments on homework / assignments

    private static String table(String kind) {
        return switch (kind == null ? "" : kind) { case "homework" -> "school_homework"; case "assignments" -> "school_assignments"; default -> throw ApiException.badRequest("Unknown item type."); };
    }

    @Transactional(readOnly = true)
    public List<Attach> attachments(String kind) {
        String t = table(kind);
        long m = teacher.teacherId();
        return jdbc.query("select h.id, h.file_id, f.file_name from " + t + " h join school_files f on f.id = h.file_id where h.institution_id = ? and h.file_id is not null"
                + " and exists (select 1 from timetable_entries te where te.teacher_id = ? and te.section_id = h.section_id and te.subject_id = h.subject_id)",
                (rs, n) -> new Attach(rs.getLong(1), rs.getLong(2), rs.getString(3)), inst(), m);
    }

    public Attach attach(String kind, Long id, AttachBody b) {
        String t = table(kind);
        teacher.requireOwnItem(t, id);
        Long fileId = b == null ? null : b.fileId();
        if (fileId != null) fileOrNull(fileId);
        jdbc.update("update " + t + " set file_id = ? where id = ? and institution_id = ?", fileId, id, inst());
        return new Attach(id, fileId, fileId == null ? null : jdbc.queryForObject("select file_name from school_files where id = ?", String.class, fileId));
    }

    // ------------------------------------------------------------------ question bank

    private static final String Q = "select q.id, q.subject_id, s.name, q.topic, q.qtype, q.question, q.marks from school_question_bank q left join subjects s on s.id = q.subject_id where q.institution_id = ? and q.teacher_id = ?";

    @Transactional(readOnly = true)
    public List<Question> questions(String text, String topic, String qtype, Long subjectId) {
        long m = teacher.teacherId();
        List<Object> a = new ArrayList<>(List.of(inst(), m));
        StringBuilder w = new StringBuilder();
        String q = clip(text, 100);
        if (q != null) { w.append(" and (lower(q.question) like ? or lower(coalesce(q.topic, '')) like ?)"); String like = "%" + q.toLowerCase().replace("%", "").replace("_", "") + "%"; a.add(like); a.add(like); }
        if (topic != null && !topic.isBlank()) { w.append(" and lower(q.topic) = lower(?)"); a.add(topic.trim()); }
        if (qtype != null && !qtype.isBlank()) { w.append(" and q.qtype = ?"); a.add(qtype.trim().toUpperCase()); }
        if (subjectId != null) { w.append(" and q.subject_id = ?"); a.add(subjectId); }
        return jdbc.query(Q + w + " order by q.created_at desc, q.id desc limit 300", (rs, n) -> new Question(rs.getLong(1), rs.getObject(2) == null ? null : rs.getLong(2), rs.getString(3), rs.getString(4), rs.getString(5), rs.getString(6), rs.getInt(7)), a.toArray());
    }

    private Object[] clean(QuestionBody b) {
        Map<String, String> e = new LinkedHashMap<>();
        String text = clip(b.text(), 2000);
        if (text == null) e.put("text", "Write the question.");
        String type = b.qtype() == null ? "" : b.qtype().trim().toUpperCase();
        if (!QTYPES.contains(type)) e.put("qtype", "Choose a question type.");
        int marks = b.marks() == null ? 1 : b.marks();
        if (marks < 1 || marks > 100) e.put("marks", "Marks must be between 1 and 100.");
        if (b.subjectId() != null) {
            List<Long> mine = teacher.myPairs().stream().map(TchDto.PairOpt::subjectId).distinct().toList();
            if (!mine.contains(b.subjectId())) e.put("subjectId", "Choose one of the subjects you teach.");
        }
        if (!e.isEmpty()) throw new FieldErrorsException(e);
        return new Object[] { text, type, marks, clip(b.topic(), 80) };
    }
    private static final List<String> QTYPES = TchStudioDto.QTYPES;

    public Question addQuestion(QuestionBody b) {
        long m = teacher.teacherId();
        Object[] c = clean(b);
        Long id = jdbc.queryForObject("insert into school_question_bank (institution_id, teacher_id, subject_id, topic, qtype, question, marks) values (?, ?, ?, ?, ?, ?, ?) returning id", Long.class, inst(), m, b.subjectId(), c[3], c[1], c[0], c[2]);
        return one(id, m);
    }

    public Question updateQuestion(Long id, QuestionBody b) {
        long m = teacher.teacherId();
        mine(id, m);
        Object[] c = clean(b);
        jdbc.update("update school_question_bank set subject_id = ?, topic = ?, qtype = ?, question = ?, marks = ? where id = ?", b.subjectId(), c[3], c[1], c[0], c[2], id);
        return one(id, m);
    }

    public void deleteQuestion(Long id) {
        long m = teacher.teacherId();
        mine(id, m);
        jdbc.update("delete from school_question_bank where id = ?", id);
    }

    private void mine(Long id, long m) {
        Integer n = jdbc.queryForObject("select count(*) from school_question_bank where id = ? and institution_id = ? and teacher_id = ?", Integer.class, id, inst(), m);
        if (n == null || n == 0) throw ApiException.notFound("Question");
    }

    private Question one(Long id, long m) {
        return jdbc.query(Q + " and q.id = ?", (rs, n) -> new Question(rs.getLong(1), rs.getObject(2) == null ? null : rs.getLong(2), rs.getString(3), rs.getString(4), rs.getString(5), rs.getString(6), rs.getInt(7)), inst(), m, id).get(0);
    }
}
