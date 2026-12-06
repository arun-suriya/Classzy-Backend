package com.centram.classzy.school.teacher;

import java.sql.Date;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.centram.classzy.audit.AuditService;
import com.centram.classzy.common.ApiException;
import com.centram.classzy.common.CurrentUser;
import com.centram.classzy.common.FieldErrorsException;
import com.centram.classzy.school.teacher.TchCommDto.*;
import com.centram.classzy.school.teacher.TchDto.PairOpt;
import com.centram.classzy.school.teacher.TchDto.Progress;
import com.centram.classzy.school.teacher.TchDto.SecOpt;
import com.centram.classzy.school.teacher.TchDto.StudentProgress;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Progress detail for one student, class reports and the teacher's own saved custom reports. All figures come from the same records the school admin sees. */
@Service
@Transactional
public class TchReportService {
    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    static final List<ColumnOpt> COLUMNS = List.of(new ColumnOpt("ADMISSION_NO", "Admission No"), new ColumnOpt("ATTENDANCE", "Attendance"), new ColumnOpt("STATUS", "Attendance Status"),
            new ColumnOpt("AVG_MARKS", "Avg. Marks"), new ColumnOpt("GRADE", "Grade"), new ColumnOpt("ASSIGNMENTS", "Assignments"), new ColumnOpt("ASSIGNMENT_AVG", "Assignment Avg."),
            new ColumnOpt("GUARDIAN", "Guardian"), new ColumnOpt("GUARDIAN_PHONE", "Guardian Phone"));

    private final JdbcTemplate jdbc;
    private final CurrentUser current;
    private final AuditService audit;
    private final TchService teacher;

    public TchReportService(JdbcTemplate jdbc, CurrentUser current, AuditService audit, TchService teacher) {
        this.jdbc = jdbc; this.current = current; this.audit = audit; this.teacher = teacher;
    }

    private long inst() { return current.institutionId(); }
    private long count(String sql, Object... a) { Long n = jdbc.queryForObject(sql, Long.class, a); return n == null ? 0 : n; }
    private static Double r1(double v) { return Math.round(v * 10.0) / 10.0; }
    private static String pc(Double v) { return v == null ? "—" : (v == Math.rint(v) ? String.valueOf((long) (double) v) : String.valueOf(v)) + "%"; }

    public List<ColumnOpt> columns() { teacher.teacherId(); return COLUMNS; }

    private String termName(Long termId) {
        if (termId == null) return null;
        List<String> n = jdbc.query("select name from terms where id = ? and institution_id = ?", (rs, i) -> rs.getString(1), termId, inst());
        if (n.isEmpty()) throw ApiException.notFound("Term");
        return n.get(0);
    }

    // ------------------------------------------------------------------ one student

    @Transactional(readOnly = true)
    public StudentDetail student(Long studentId, Long termId) {
        teacher.teacherId();
        termName(termId);
        List<Object[]> r = jdbc.query("select section_id, full_name, admission_no, guardian_name, guardian_relation from students where id = ? and institution_id = ? and active",
                (rs, n) -> new Object[] { (Long) rs.getObject(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5) }, studentId, inst());
        if (r.isEmpty() || r.get(0)[0] == null) throw ApiException.notFound("Student");
        Object[] st = r.get(0);
        long sectionId = (Long) st[0];
        SecOpt sec = teacher.requireSection(sectionId);
        Progress p = teacher.progressFor(sectionId, null, termId);
        StudentProgress row = p.rows().stream().filter((x) -> x.studentId() == studentId).findFirst().orElseThrow(() -> ApiException.notFound("Student"));

        // Subjects in scope: all of the class's subjects for the class teacher, otherwise the ones this teacher teaches in the section.
        Map<Long, String> subjects = new LinkedHashMap<>();
        if (sec.classTeacher()) jdbc.query("select su.id, su.name from class_subjects cs join subjects su on su.id = cs.subject_id where cs.class_id = ? order by su.name", (rs) -> { subjects.put(rs.getLong(1), rs.getString(2)); }, sec.classId());
        else for (PairOpt po : teacher.myPairs()) if (po.sectionId() == sectionId) subjects.put(po.subjectId(), po.subject());

        LocalDate[] range = teacher.termDates(termId);
        String termJoin = termId == null ? "" : " and exists (select 1 from school_exams ex where ex.id = mk.exam_id and ex.term_id = ?)";
        List<Object> ea = new ArrayList<>(List.of(sectionId, sec.classId(), studentId));
        if (termId != null) ea.add(termId);
        String base = " from school_exam_marks mk join school_exam_results r on r.exam_id = mk.exam_id and r.subject_id = mk.subject_id and r.section_id = ? and r.status = 'APPROVED'"
                + " join school_exam_papers p on p.exam_id = mk.exam_id and p.subject_id = mk.subject_id and p.class_id = ? where mk.student_id = ?" + termJoin;
        Map<Long, Double> exam = new LinkedHashMap<>();
        jdbc.query("select mk.subject_id, avg(mk.marks / p.max_marks * 100)" + base + " and mk.marks is not null group by mk.subject_id", (rs) -> { exam.put(rs.getLong(1), r1(rs.getDouble(2))); }, ea.toArray());
        Map<Long, Object[]> asg = new LinkedHashMap<>();
        List<Object> aa = new ArrayList<>(List.of(studentId, sectionId));
        if (range != null) { aa.add(Date.valueOf(range[0])); aa.add(Date.valueOf(range[1])); }
        jdbc.query("select a.subject_id, count(a.id), count(x.assignment_id), avg(case when x.marks is not null then x.marks / a.max_marks * 100 end) from school_assignments a"
                + " left join school_assignment_submissions x on x.assignment_id = a.id and x.student_id = ? where a.section_id = ? and a.status = 'PUBLISHED'" + (range == null ? "" : " and a.due_date between ? and ?") + " group by a.subject_id",
                (rs) -> { double v = rs.getDouble(4); asg.put(rs.getLong(1), new Object[] { rs.getInt(2), rs.getInt(3), rs.wasNull() ? null : r1(v) }); }, aa.toArray());
        List<SubjectProg> subs = new ArrayList<>();
        for (Map.Entry<Long, String> s : subjects.entrySet()) {
            Object[] a = asg.get(s.getKey());
            subs.add(new SubjectProg(s.getValue(), exam.get(s.getKey()), a == null ? null : (Double) a[2], a == null ? 0 : (Integer) a[1], a == null ? 0 : (Integer) a[0]));
        }
        List<ExamProg> exams = new ArrayList<>();
        jdbc.query("select ex2.name, su.name, p.exam_date, mk.marks, p.max_marks, mk.absent, mk.subject_id" + base.replace(" where mk.student_id", " join school_exams ex2 on ex2.id = mk.exam_id join subjects su on su.id = mk.subject_id where mk.student_id")
                + " and (mk.marks is not null or mk.absent) order by p.exam_date desc, ex2.id desc limit 60",
                (rs) -> { if (subjects.containsKey(rs.getLong(7))) exams.add(new ExamProg(rs.getString(1), rs.getString(2), rs.getDate(3).toLocalDate().toString(), rs.getBigDecimal(4) == null ? null : rs.getBigDecimal(4).doubleValue(), rs.getBigDecimal(5).doubleValue(), rs.getBoolean(6))); }, ea.toArray());
        String guardian = st[3] == null || ((String) st[3]).isBlank() ? null : (st[4] == null || ((String) st[4]).isBlank() ? (String) st[3] : st[3] + " (" + st[4] + ")");
        return new StudentDetail(studentId, (String) st[1], (String) st[2], sec.label(), guardian, row.attendancePct(), row.examPct(), row.grade(), row.assignmentPct(), p.minAttendance(), subs, exams);
    }

    // ------------------------------------------------------------------ reports

    private List<String> checkColumns(List<String> in) {
        Set<String> out = new LinkedHashSet<>();
        if (in != null) for (String c : in) if (c != null && COLUMNS.stream().anyMatch((o) -> o.code().equals(c.trim().toUpperCase()))) out.add(c.trim().toUpperCase());
        if (out.isEmpty()) throw new FieldErrorsException(Map.of("columns", "Choose at least one column."));
        return new ArrayList<>(out);
    }

    @Transactional(readOnly = true)
    public ReportTable run(ReportBody b) {
        teacher.teacherId();
        if (b.sectionId() == null) throw new FieldErrorsException(Map.of("sectionId", "Choose a class."));
        List<String> cols = checkColumns(b.columns());
        SecOpt sec = teacher.requireSection(b.sectionId());
        String term = termName(b.termId());
        Progress p = teacher.progressFor(sec.sectionId(), null, b.termId());
        Map<Long, String[]> guardians = new LinkedHashMap<>();
        if (cols.contains("GUARDIAN") || cols.contains("GUARDIAN_PHONE")) jdbc.query("select id, guardian_name, guardian_relation, guardian_phone from students where section_id = ? and institution_id = ?",
                (rs) -> { String g = rs.getString(2); guardians.put(rs.getLong(1), new String[] { g == null || g.isBlank() ? "—" : (rs.getString(3) == null || rs.getString(3).isBlank() ? g : g + " (" + rs.getString(3) + ")"), rs.getString(4) == null || rs.getString(4).isBlank() ? "—" : rs.getString(4) }); }, sec.sectionId(), inst());
        List<String> heads = new ArrayList<>(List.of("#", "Student"));
        for (String c : cols) heads.add(COLUMNS.stream().filter((o) -> o.code().equals(c)).findFirst().get().label());
        List<List<String>> rows = new ArrayList<>();
        int i = 0;
        for (StudentProgress s : p.rows()) {
            List<String> r = new ArrayList<>(List.of(String.valueOf(++i), s.name()));
            for (String c : cols) r.add(switch (c) {
                case "ADMISSION_NO" -> s.admissionNo() == null ? "—" : s.admissionNo();
                case "ATTENDANCE" -> pc(s.attendancePct());
                case "STATUS" -> s.attendancePct() == null ? "No data" : s.attendancePct() < p.minAttendance() ? "Low" : "Regular";
                case "AVG_MARKS" -> pc(s.examPct());
                case "GRADE" -> s.grade() == null ? "—" : s.grade();
                case "ASSIGNMENTS" -> s.assignmentsTotal() == 0 ? "—" : s.assignmentsDone() + " / " + s.assignmentsTotal();
                case "ASSIGNMENT_AVG" -> pc(s.assignmentPct());
                case "GUARDIAN" -> guardians.getOrDefault(s.studentId(), new String[] { "—", "—" })[0];
                default -> guardians.getOrDefault(s.studentId(), new String[] { "—", "—" })[1];
            });
            rows.add(r);
        }
        String title = b.title() == null || b.title().isBlank() ? "Class report" : b.title().trim();
        return new ReportTable(title, sec.label() + (term == null ? " · last 90 days" : " · " + term), heads, rows);
    }

    // ------------------------------------------------------------------ saved reports

    @Transactional(readOnly = true)
    public List<Saved> saved() {
        long me = teacher.teacherId();
        return jdbc.query("select r.id, r.name, r.source, r.section_id, c.name || ' – ' || s.name, r.term_id, r.columns from tch_saved_reports r left join sections s on s.id = r.section_id left join school_classes c on c.id = s.school_class_id"
                + " where r.teacher_id = ? and r.institution_id = ? order by lower(r.name)",
                (rs, n) -> new Saved(rs.getLong(1), rs.getString(2), rs.getString(3), (Long) rs.getObject(4), rs.getString(5), (Long) rs.getObject(6), List.of(rs.getString(7).split(","))), me, inst());
    }

    public Saved save(SavedBody b) {
        long me = teacher.teacherId();
        String name = b.name() == null ? "" : b.name().trim();
        Map<String, String> e = new LinkedHashMap<>();
        if (name.isEmpty()) e.put("name", "Required.");
        else if (name.length() > 100) e.put("name", "Use 100 characters or fewer.");
        List<String> cols = List.of();
        try { cols = checkColumns(b.columns()); } catch (FieldErrorsException x) { e.put("columns", "Choose at least one column."); }
        if (b.sectionId() != null) teacher.requireSection(b.sectionId());
        termName(b.termId());
        if (!e.isEmpty()) throw new FieldErrorsException(e);
        if (count("select count(*) from tch_saved_reports where teacher_id = ? and lower(name) = lower(?)", me, name) > 0) throw new FieldErrorsException(Map.of("name", "You already have a report with this name."));
        Long id = jdbc.queryForObject("insert into tch_saved_reports (institution_id, teacher_id, name, columns, section_id, term_id) values (?, ?, ?, ?, ?, ?) returning id", Long.class, inst(), me, name, String.join(",", cols), b.sectionId(), b.termId());
        audit.record("TEACHER_REPORT_SAVED", "REPORT", id, inst(), "Report \"" + name + "\" saved by " + teacher.teacherName());
        return saved().stream().filter((s) -> s.id() == id).findFirst().get();
    }

    public void delete(Long id) {
        long me = teacher.teacherId();
        if (jdbc.update("delete from tch_saved_reports where id = ? and teacher_id = ?", id, me) == 0) throw ApiException.notFound("Report");
    }
}
