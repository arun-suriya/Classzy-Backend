package com.centram.classzy.school.teacher;

import java.sql.Date;
import java.sql.Time;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.centram.classzy.audit.AuditService;
import com.centram.classzy.common.ApiException;
import com.centram.classzy.common.CurrentUser;
import com.centram.classzy.common.FieldErrorsException;
import com.centram.classzy.school.teacher.TchStudioDto.*;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Tests a teacher sets from the portal. A test is a normal school exam (type Unit Test) with one paper for the teacher's class and subject, so it appears in
 * School Admin > Examinations and its marks go through the same entry, submit and approve steps.
 */
@Service
@Transactional
public class TchTestService {
    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private static final DateTimeFormatter HM = DateTimeFormatter.ofPattern("HH:mm");
    private static final String YEAR = "(select y.id from academic_years y where y.institution_id = ? and y.active order by y.is_current desc, y.start_date desc limit 1)";

    private final JdbcTemplate jdbc;
    private final CurrentUser current;
    private final AuditService audit;
    private final TchService teacher;
    private final TchBankService bank;

    public TchTestService(JdbcTemplate jdbc, CurrentUser current, AuditService audit, TchService teacher, TchBankService bank) {
        this.jdbc = jdbc; this.current = current; this.audit = audit; this.teacher = teacher; this.bank = bank;
    }

    private long inst() { return current.institutionId(); }
    private static String clip(String s, int max) { if (s == null) return null; String t = s.trim(); return t.isEmpty() ? null : (t.length() > max ? t.substring(0, max) : t); }
    private static String hm(Time t) { return t == null ? null : t.toLocalTime().format(HM); }

    @Transactional(readOnly = true)
    public List<TermOpt> terms() {
        teacher.teacherId();
        return jdbc.query("select id, name from terms where institution_id = ? and active and academic_year_id = " + YEAR + " order by start_date", (rs, n) -> new TermOpt(rs.getLong(1), rs.getString(2)), inst(), inst());
    }

    private static final String LIST = "select e.id, s.id, c.name || ' – ' || s.name, su.id, su.name, e.name, e.term_id, t.name, p.exam_date, p.start_time, p.end_time, p.max_marks, e.status, p.teacher_id, p.instructions, p.file_id, f.file_name,"
            + " coalesce(r.status, 'DRAFT'),"
            + " (select count(*) from school_exam_marks mk join students st on st.id = mk.student_id where mk.exam_id = e.id and mk.subject_id = su.id and st.section_id = s.id and st.active),"
            + " (select count(*) from students st where st.section_id = s.id and st.active)"
            + " from school_exams e join school_exam_sections es on es.exam_id = e.id join sections s on s.id = es.section_id and s.active join school_classes c on c.id = s.school_class_id"
            + " join (select distinct section_id, subject_id from timetable_entries where teacher_id = ?) tp on tp.section_id = s.id join subjects su on su.id = tp.subject_id"
            + " join school_exam_papers p on p.exam_id = e.id and p.class_id = s.school_class_id and p.subject_id = su.id"
            + " left join terms t on t.id = e.term_id left join school_files f on f.id = p.file_id"
            + " left join school_exam_results r on r.exam_id = e.id and r.subject_id = su.id and r.section_id = s.id"
            + " where e.institution_id = ? and (e.status = 'PUBLISHED' or p.teacher_id = ?) and c.academic_year_id = " + YEAR;

    private TestRow row(java.sql.ResultSet rs, long me) throws java.sql.SQLException {
        LocalDate d = rs.getDate(9).toLocalDate();
        String st = rs.getString(13);
        Object tid = rs.getObject(14);
        boolean mine = tid != null && ((Number) tid).longValue() == me;
        String res = rs.getString(18);
        String phase = "DRAFT".equals(st) ? "Draft" : (d.isBefore(LocalDate.now(IST)) ? "Completed" : "Scheduled");
        return new TestRow(rs.getLong(1), rs.getLong(2), rs.getLong(4), rs.getString(3), rs.getString(5), rs.getString(6), rs.getObject(7) == null ? null : rs.getLong(7), rs.getString(8), d.toString(), hm(rs.getTime(10)), hm(rs.getTime(11)),
                rs.getBigDecimal(12).doubleValue(), st, phase, mine, mine && !"APPROVED".equals(res), rs.getString(15), rs.getObject(16) == null ? null : rs.getLong(16), rs.getString(17), res, rs.getInt(19), rs.getInt(20));
    }

    @Transactional(readOnly = true)
    public List<TestRow> list(Long sectionId, Long termId, Long subjectId) {
        long me = teacher.teacherId();
        List<Object> a = new ArrayList<>(List.of(me, inst(), me, inst()));
        StringBuilder w = new StringBuilder();
        if (sectionId != null) { w.append(" and s.id = ?"); a.add(sectionId); }
        if (termId != null) { w.append(" and e.term_id = ?"); a.add(termId); }
        if (subjectId != null) { w.append(" and su.id = ?"); a.add(subjectId); }
        return jdbc.query(LIST + w + " order by p.exam_date desc, e.id desc, c.name, s.name, su.name limit 300", (rs, n) -> row(rs, me), a.toArray());
    }

    private TestRow find(long me, Long examId, Long sectionId, Long subjectId) {
        List<TestRow> r = jdbc.query(LIST + " and e.id = ? and s.id = ? and su.id = ?", (rs, n) -> row(rs, me), me, inst(), me, inst(), examId, sectionId, subjectId);
        if (r.isEmpty()) throw ApiException.notFound("Test");
        return r.get(0);
    }

    // ------------------------------------------------------------------ writing

    private record Clean(String name, LocalDate date, LocalTime start, LocalTime end, double marks, String instructions, boolean publish) {}

    private Clean clean(TestBody b, Map<String, String> e) {
        String name = clip(b.name(), 120);
        if (name == null) e.put("name", "Enter the test name.");
        LocalDate date = null;
        try { date = LocalDate.parse(b.date() == null ? "" : b.date().trim()); } catch (DateTimeParseException x) { e.put("date", "Choose the test date."); }
        LocalTime start = LocalTime.of(9, 0), end = LocalTime.of(10, 0);
        try { if (b.startTime() != null && !b.startTime().isBlank()) start = LocalTime.parse(b.startTime().trim()); } catch (DateTimeParseException x) { e.put("startTime", "Use a time like 09:00."); }
        try { if (b.endTime() != null && !b.endTime().isBlank()) end = LocalTime.parse(b.endTime().trim()); } catch (DateTimeParseException x) { e.put("endTime", "Use a time like 10:00."); }
        if (!e.containsKey("startTime") && !e.containsKey("endTime") && !end.isAfter(start)) e.put("endTime", "End time must be after the start time.");
        double marks = b.maxMarks() == null ? 0 : b.maxMarks();
        if (marks <= 0 || marks > 1000) e.put("maxMarks", "Total marks must be between 1 and 1000.");
        String ins = clip(b.instructions(), 2000);
        String st = b.status() == null ? "DRAFT" : b.status().trim().toUpperCase();
        if (!st.equals("DRAFT") && !st.equals("PUBLISHED")) e.put("status", "Choose draft or schedule.");
        return new Clean(name, date, start, end, marks, ins, "PUBLISHED".equals(st));
    }

    private void touchDates(long examId) {
        jdbc.update("update school_exams set start_date = (select min(exam_date) from school_exam_papers where exam_id = ?), end_date = (select max(exam_date) from school_exam_papers where exam_id = ?), updated_at = now() where id = ?", examId, examId, examId);
    }

    public Map<String, Object> create(TestBody b) {
        long me = teacher.teacherId();
        teacher.requirePair(b.sectionId(), b.subjectId());
        Map<String, String> e = new LinkedHashMap<>();
        Clean c = clean(b, e);
        Object[] sec = jdbc.query("select s.school_class_id, c.academic_year_id, c.name || ' – ' || s.name from sections s join school_classes c on c.id = s.school_class_id where s.id = ? and s.institution_id = ?",
                (rs, n) -> new Object[] { rs.getLong(1), rs.getLong(2), rs.getString(3) }, b.sectionId(), inst()).get(0);
        long classId = (Long) sec[0], yearId = (Long) sec[1];
        if (count("select count(*) from class_subjects where class_id = ? and subject_id = ?", classId, b.subjectId()) == 0) e.put("subjectId", "That subject isn't part of this class's curriculum.");
        if (b.termId() != null && count("select count(*) from terms where id = ? and institution_id = ? and academic_year_id = ?", b.termId(), inst(), yearId) == 0) e.put("termId", "Choose a term of this academic year.");
        if (b.termId() == null && count("select count(*) from terms where institution_id = ? and active and academic_year_id = ?", inst(), yearId) > 0) e.put("termId", "Choose a term.");
        if (b.fileId() != null) { try { bank.fileOrNull(b.fileId()); } catch (ApiException x) { e.put("fileId", x.getMessage()); } }
        if (!e.isEmpty()) throw new FieldErrorsException(e);

        List<Object[]> same = jdbc.query("select id, status from school_exams where institution_id = ? and academic_year_id = ? and lower(name) = lower(?)", (rs, n) -> new Object[] { rs.getLong(1), rs.getString(2) }, inst(), yearId, c.name());
        long examId;
        if (same.isEmpty()) {
            examId = jdbc.queryForObject("insert into school_exams (institution_id, name, academic_year_id, term_id, exam_type, start_date, end_date, status, created_by) values (?, ?, ?, ?, 'UNIT_TEST', ?, ?, ?, ?) returning id", Long.class,
                    inst(), c.name(), yearId, b.termId(), Date.valueOf(c.date()), Date.valueOf(c.date()), c.publish() ? "PUBLISHED" : "DRAFT", teacher.teacherName());
        } else {
            examId = (Long) same.get(0)[0];
            if (count("select count(*) from school_exam_papers where exam_id = ? and teacher_id is not null", examId) == 0) throw new FieldErrorsException(Map.of("name", "An exam called \"" + c.name() + "\" already exists. Choose a different test name."));
            if (c.publish() && !"PUBLISHED".equals(same.get(0)[1])) jdbc.update("update school_exams set status = 'PUBLISHED', updated_at = now() where id = ?", examId);
        }
        List<Object[]> paper = jdbc.query("select exam_date, max_marks, teacher_id from school_exam_papers where exam_id = ? and class_id = ? and subject_id = ?", (rs, n) -> new Object[] { rs.getDate(1).toLocalDate(), rs.getBigDecimal(2).doubleValue(), rs.getObject(3) }, examId, classId, b.subjectId());
        if (paper.isEmpty()) {
            jdbc.update("insert into school_exam_papers (exam_id, class_id, subject_id, exam_date, start_time, end_time, max_marks, teacher_id, instructions, file_id) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                    examId, classId, b.subjectId(), Date.valueOf(c.date()), Time.valueOf(c.start()), Time.valueOf(c.end()), c.marks(), me, c.instructions(), b.fileId());
        } else {
            Object[] p = paper.get(0);
            if (!c.date().equals(p[0]) || Math.abs(c.marks() - (Double) p[1]) > 0.001) throw new FieldErrorsException(Map.of("name", "This test already has a paper for that class and subject on " + p[0] + " for " + p[1] + " marks. Use the same date and marks, or another test name."));
        }
        jdbc.update("insert into school_exam_sections (exam_id, section_id) values (?, ?) on conflict do nothing", examId, b.sectionId());
        touchDates(examId);
        audit.record("TEACHER_TEST_CREATED", "EXAM", examId, inst(), "Test " + c.name() + " set for " + sec[2] + " by " + teacher.teacherName());
        return Map.of("examId", examId);
    }

    public Map<String, Object> update(Long examId, Long sectionId, Long subjectId, TestBody b) {
        long me = teacher.teacherId();
        teacher.requirePair(sectionId, subjectId);
        TestRow cur = find(me, examId, sectionId, subjectId);
        if (!cur.mine()) throw ApiException.conflict("You can only edit tests you created.");
        if (!cur.canEdit()) throw ApiException.conflict("The results of this test are approved, so it can't be edited.");
        Map<String, String> e = new LinkedHashMap<>();
        Clean c = clean(b, e);
        long classId = jdbc.queryForObject("select school_class_id from sections where id = ?", Long.class, sectionId);
        long yearId = jdbc.queryForObject("select academic_year_id from school_exams where id = ?", Long.class, examId);
        boolean sole = count("select count(*) from school_exam_papers where exam_id = ?", examId) == 1;
        boolean marksIn = count("select count(*) from school_exam_marks where exam_id = ? and subject_id = ? and marks is not null", examId, subjectId) > 0;
        if (marksIn && Math.abs(c.marks() - cur.maxMarks()) > 0.001) e.put("maxMarks", "Marks have already been entered, so the total can't change.");
        if (b.termId() != null && count("select count(*) from terms where id = ? and institution_id = ? and academic_year_id = ?", b.termId(), inst(), yearId) == 0) e.put("termId", "Choose a term of this academic year.");
        if (b.fileId() != null) { try { bank.fileOrNull(b.fileId()); } catch (ApiException x) { e.put("fileId", x.getMessage()); } }
        if (c.name() != null && !c.name().equalsIgnoreCase(cur.name())) {
            if (!sole) e.put("name", "Other classes use this test too, so its name can't be changed here.");
            else if (count("select count(*) from school_exams where institution_id = ? and academic_year_id = ? and lower(name) = lower(?) and id <> ?", inst(), yearId, c.name(), examId) > 0) e.put("name", "A test with this name already exists.");
        }
        boolean anyMarks = count("select count(*) from school_exam_marks where exam_id = ?", examId) > 0;
        if (!c.publish() && "PUBLISHED".equals(cur.examStatus()) && (!sole || anyMarks)) e.put("status", "This test is scheduled for students and can't go back to draft.");
        if (!e.isEmpty()) throw new FieldErrorsException(e);
        jdbc.update("update school_exam_papers set exam_date = ?, start_time = ?, end_time = ?, max_marks = ?, instructions = ?, file_id = ? where exam_id = ? and class_id = ? and subject_id = ?",
                Date.valueOf(c.date()), Time.valueOf(c.start()), Time.valueOf(c.end()), c.marks(), c.instructions(), b.fileId(), examId, classId, subjectId);
        jdbc.update("update school_exams set name = ?, term_id = ?, status = ?, updated_at = now() where id = ?", sole ? c.name() : cur.name(), b.termId(), c.publish() || "PUBLISHED".equals(cur.examStatus()) ? "PUBLISHED" : "DRAFT", examId);
        touchDates(examId);
        audit.record("TEACHER_TEST_UPDATED", "EXAM", examId, inst(), "Test " + cur.name() + " updated by " + teacher.teacherName());
        return Map.of("examId", examId);
    }

    public void cancel(Long examId, Long sectionId, Long subjectId) {
        long me = teacher.teacherId();
        teacher.requirePair(sectionId, subjectId);
        TestRow cur = find(me, examId, sectionId, subjectId);
        if (!cur.mine()) throw ApiException.conflict("You can only remove tests you created.");
        if (cur.entered() > 0 || !cur.canEdit()) throw ApiException.conflict("Marks have already been entered for this test, so it can't be removed.");
        long classId = jdbc.queryForObject("select school_class_id from sections where id = ?", Long.class, sectionId);
        jdbc.update("delete from school_exam_results where exam_id = ? and subject_id = ?", examId, subjectId);
        jdbc.update("delete from school_exam_papers where exam_id = ? and class_id = ? and subject_id = ?", examId, classId, subjectId);
        if (count("select count(*) from school_exam_papers where exam_id = ? and class_id = ?", examId, classId) == 0)
            jdbc.update("delete from school_exam_sections where exam_id = ? and section_id in (select id from sections where school_class_id = ?)", examId, classId);
        if (count("select count(*) from school_exam_papers where exam_id = ?", examId) == 0) jdbc.update("delete from school_exams where id = ?", examId); else touchDates(examId);
        audit.record("TEACHER_TEST_REMOVED", "EXAM", examId, inst(), "Test " + cur.name() + " removed for " + cur.sectionLabel() + " by " + teacher.teacherName());
    }

    private int count(String sql, Object... a) { Integer n = jdbc.queryForObject(sql, Integer.class, a); return n == null ? 0 : n; }
}
