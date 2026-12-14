package com.centram.classzy.school.student;

import java.io.IOException;
import java.sql.Date;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import com.centram.classzy.audit.AuditService;
import com.centram.classzy.common.ApiException;
import com.centram.classzy.common.CurrentUser;
import com.centram.classzy.school.student.StuAsgDto.*;
import com.centram.classzy.school.student.StuDto.Child;
import com.centram.classzy.school.student.StuTtDto.Res;
import com.centram.classzy.school.student.StuTtDto.Teacher;

import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

/**
 * Student / parent Assignments area. Lists the assignments and homework the teachers published for the child's section,
 * lets the child (or a parent) submit files online, and shows marks and feedback entered by the teacher.
 * Submissions are kept in stu_submissions; when the teacher-side row table has the usual columns a row is also written there
 * so the teacher's "submitted" count and grading screen see it.
 */
@Service
@Transactional
public class StuAsgService {
    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private static final int MAX_FILES = 3;
    private static final long MAX_BYTES = 10L * 1024 * 1024;
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("dd MMM yyyy, hh:mm a", Locale.ENGLISH);

    private final JdbcTemplate jdbc;
    private final CurrentUser current;
    private final AuditService audit;
    private final StuService stu;
    private Set<String> aCols, xCols;

    public StuAsgService(JdbcTemplate jdbc, CurrentUser current, AuditService audit, StuService stu) { this.jdbc = jdbc; this.current = current; this.audit = audit; this.stu = stu; }

    private long inst() { return current.institutionId(); }
    private long uid() { return current.principal().userId(); }
    private static LocalDate today() { return LocalDate.now(IST); }
    private static double round1(double v) { return Math.round(v * 10.0) / 10.0; }
    private static String day(Date d) { return d == null ? null : d.toLocalDate().toString(); }
    private static long sec(Child c) { return c.sectionId() == null ? 0 : c.sectionId(); }
    private static String stamp(java.sql.Timestamp t) { return t == null ? null : t.toInstant().atZone(IST).format(STAMP); }

    private Set<String> columns(String table) {
        return new HashSet<>(jdbc.query("select column_name from information_schema.columns where table_name = ? and table_schema = current_schema()", (rs, n) -> rs.getString(1), table));
    }
    private synchronized Set<String> aCols() { if (aCols == null) aCols = columns("school_assignments"); return aCols; }
    private synchronized Set<String> xCols() { if (xCols == null) xCols = columns("school_assignment_submissions"); return xCols; }
    private static String first(Set<String> have, String... names) { for (String n : names) if (have.contains(n)) return n; return null; }

    private static String kindOf(String k) {
        String s = k == null ? "" : k.trim().toUpperCase();
        if (!s.equals("ASSIGNMENT") && !s.equals("HOMEWORK")) throw ApiException.badRequest("Unknown item type.");
        return s;
    }

    // ------------------------------------------------------------------ loading

    private record Grade(double from, double to, String name) {}
    private List<Grade> grades() {
        try {
            return jdbc.query("select g.marks_from, g.marks_to, g.grade from grades g where g.grading_system_id = (select gs.id from grading_systems gs where gs.institution_id = ? and gs.active order by gs.id limit 1)",
                    (rs, n) -> new Grade(rs.getDouble(1), rs.getDouble(2), rs.getString(3)), inst());
        } catch (DataAccessException e) { return List.of(); }
    }
    private static String gradeOf(List<Grade> gs, Double pct) {
        if (pct == null) return null;
        double p = Math.floor(pct + 0.5);
        return gs.stream().filter((g) -> p >= g.from() && p <= g.to()).map(Grade::name).findFirst().orElse(null);
    }

    private String itemSql(boolean assignments) {
        if (!assignments) {
            return "select 'HOMEWORK', h.id, h.title, su.name, 'Homework', null::date, h.due_date, null::numeric, null::numeric, false, null::text, ss.status, ss.submitted_at, (select count(*) from stu_asg_reads r where r.user_id = ? and r.kind = 'HOMEWORK' and r.ref_id = h.id)"
                    + " from school_homework h join subjects su on su.id = h.subject_id left join stu_submissions ss on ss.kind = 'HOMEWORK' and ss.ref_id = h.id and ss.student_id = ?"
                    + " where h.institution_id = ? and h.section_id = ? and h.status = 'PUBLISHED'";
        }
        String type = first(aCols(), "assignment_type", "type", "kind", "category"), asg = first(aCols(), "assigned_date", "issue_date", "start_date", "assign_date", "created_at");
        String rem = first(xCols(), "remarks", "feedback", "comments", "teacher_remarks");
        return "select 'ASSIGNMENT', a.id, a.title, su.name, " + (type == null ? "'Assignment'" : "coalesce(initcap(lower(cast(a." + type + " as text))), 'Assignment')") + ", " + (asg == null ? "null::date" : "cast(a." + asg + " as date)")
                + ", a.due_date, a.max_marks, x.marks, (x.assignment_id is not null), " + (rem == null ? "null::text" : "cast(x." + rem + " as text)") + ", ss.status, ss.submitted_at, (select count(*) from stu_asg_reads r where r.user_id = ? and r.kind = 'ASSIGNMENT' and r.ref_id = a.id)"
                + " from school_assignments a join subjects su on su.id = a.subject_id left join school_assignment_submissions x on x.assignment_id = a.id and x.student_id = ?"
                + " left join stu_submissions ss on ss.kind = 'ASSIGNMENT' and ss.ref_id = a.id and ss.student_id = ? where a.institution_id = ? and a.section_id = ? and a.status = 'PUBLISHED'";
    }

    private List<Item> items(Child c) {
        List<Grade> gs = grades();
        LocalDate t = today();
        List<Item> out = new ArrayList<>();
        java.util.function.Function<String, org.springframework.jdbc.core.RowMapper<Item>> mapper = (k) -> (rs, n) -> {
            LocalDate due = rs.getDate(7).toLocalDate();
            Object marks = rs.getObject(9);
            Integer max = rs.getObject(8) == null ? null : (int) Math.round(rs.getDouble(8));
            boolean teacherRow = rs.getBoolean(10);
            String my = rs.getString(12);
            String status = marks != null ? "GRADED" : teacherRow || "SUBMITTED".equals(my) ? "SUBMITTED" : "DRAFT".equals(my) ? "DRAFT" : due.isBefore(t) ? "OVERDUE" : "PENDING";
            Double m = marks == null ? null : round1(((Number) marks).doubleValue());
            Double pct = m == null || max == null || max <= 0 ? null : round1(m * 100.0 / max);
            String subAt = stamp(rs.getTimestamp(13));
            return new Item(rs.getString(1), rs.getLong(2), rs.getString(3), rs.getString(4), rs.getString(5), day(rs.getDate(6)), due.toString(), status, max, m, gradeOf(gs, pct), subAt, rs.getString(11), marks != null && rs.getLong(14) == 0);
        };
        out.addAll(jdbc.query(itemSql(true), mapper.apply("A"), uid(), c.id(), c.id(), inst(), sec(c)));
        out.addAll(jdbc.query(itemSql(false), mapper.apply("H"), uid(), c.id(), inst(), sec(c)));
        out.sort(Comparator.comparing(Item::due).reversed().thenComparing(Item::id));
        return out;
    }

    private static boolean open(Item i) { return !i.status().equals("SUBMITTED") && !i.status().equals("GRADED"); }

    // ------------------------------------------------------------------ overview and lists

    @Transactional(readOnly = true)
    public Overview overview(Long child) {
        Child c = stu.pick(child);
        List<Item> all = items(c);
        int pending = (int) all.stream().filter(StuAsgService::open).count(), graded = (int) all.stream().filter((i) -> i.status().equals("GRADED")).count();
        Map<String, Integer> by = new LinkedHashMap<>();
        all.forEach((i) -> by.merge(i.subject(), 1, Integer::sum));
        String t = today().toString();
        List<Item> upcoming = all.stream().filter((i) -> open(i) && i.due().compareTo(t) >= 0).sorted(Comparator.comparing(Item::due)).limit(3).toList();
        List<Item> subs = all.stream().filter((i) -> i.submittedAt() != null).sorted(Comparator.comparing(Item::due).reversed()).limit(4).toList();
        List<Item> fb = all.stream().filter((i) -> i.status().equals("GRADED")).limit(3).toList();
        String term = jdbc.query("select name from terms where institution_id = ? and ? between start_date and end_date order by start_date limit 1", (rs, n) -> rs.getString(1), inst(), Date.valueOf(today())).stream().findFirst().orElse(null);
        return new Overview(c, stu.yearName(), term, StuService.label(c), all.size(), pending, all.size() - pending - graded, graded, by.entrySet().stream().map((e) -> new SubjCount(e.getKey(), e.getValue())).toList(),
                upcoming, all.stream().limit(6).toList(), subs, fb);
    }

    /** view: ALL, SUBMISSIONS (already handed in) or FEEDBACK (graded or waiting for review). */
    @Transactional(readOnly = true)
    public Page list(Long child, String view, String subject, String type, String status, String from, String to, String q, int page, int size) {
        Child c = stu.pick(child);
        List<Item> all = items(c);
        String v = view == null ? "ALL" : view.trim().toUpperCase();
        LocalDate f = parse(from), tt = parse(to);
        String needle = q == null ? "" : q.trim().toLowerCase();
        String st = status == null || status.isBlank() || status.equalsIgnoreCase("ALL") ? null : status.trim().toUpperCase();
        List<Item> rows = all.stream().filter((i) -> switch (v) { case "SUBMISSIONS" -> i.status().equals("SUBMITTED") || i.status().equals("GRADED"); case "FEEDBACK" -> i.status().equals("SUBMITTED") || i.status().equals("GRADED"); default -> true; })
                .filter((i) -> subject == null || subject.isBlank() || subject.equals("ALL") || i.subject().equals(subject))
                .filter((i) -> type == null || type.isBlank() || type.equals("ALL") || i.type().equalsIgnoreCase(type))
                .filter((i) -> st == null || (st.equals("PENDING") ? open(i) : i.status().equals(st)))
                .filter((i) -> f == null || i.due().compareTo(f.toString()) >= 0).filter((i) -> tt == null || i.due().compareTo(tt.toString()) <= 0)
                .filter((i) -> needle.isEmpty() || i.title().toLowerCase().contains(needle) || i.subject().toLowerCase().contains(needle)).toList();
        int sz = Math.max(5, Math.min(size, 50)), pg = Math.max(page, 1);
        int a = Math.min((pg - 1) * sz, rows.size());
        return new Page(rows.subList(a, Math.min(a + sz, rows.size())), rows.size(), pg, sz, new ArrayList<>(new LinkedHashSet<>(all.stream().map(Item::subject).sorted().toList())), new ArrayList<>(new LinkedHashSet<>(all.stream().map(Item::type).sorted().toList())));
    }
    private static LocalDate parse(String s) {
        if (s == null || s.isBlank()) return null;
        try { return LocalDate.parse(s.trim()); } catch (java.time.format.DateTimeParseException e) { throw ApiException.badRequest("Pick a valid date."); }
    }

    // ------------------------------------------------------------------ one item

    private Item find(Child c, String kind, long id) {
        return items(c).stream().filter((i) -> i.kind().equals(kind) && i.id() == id).findFirst().orElseThrow(() -> ApiException.notFound("Assignment"));
    }

    @Transactional(readOnly = true)
    public Detail detail(Long child, String k, Long id) {
        Child c = stu.pick(child);
        String kind = kindOf(k);
        Item it = find(c, kind, id);
        boolean asg = kind.equals("ASSIGNMENT");
        String tbl = asg ? "school_assignments" : "school_homework";
        String instrCol = asg ? first(aCols(), "instructions") : null;
        Object[] row = jdbc.query("select a.description, " + (instrCol == null ? "null" : "a." + instrCol) + ", a.file_id, f.file_name, su.id from " + tbl + " a join subjects su on su.id = a.subject_id left join school_files f on f.id = a.file_id where a.id = ? and a.institution_id = ?",
                (rs, n) -> new Object[] { rs.getString(1), rs.getString(2), rs.getObject(3), rs.getString(4), rs.getLong(5) }, id, inst()).stream().findFirst().orElseThrow(() -> ApiException.notFound("Assignment"));
        long subjectId = (Long) row[4];
        Teacher teacher = jdbc.query("select te.id, te.full_name, u.email from timetable_entries t join teachers te on te.id = t.teacher_id left join users u on u.id = te.user_id where t.institution_id = ? and t.section_id = ? and t.subject_id = ? group by te.id, te.full_name, u.email order by count(*) desc limit 1",
                (rs, n) -> new Teacher(rs.getLong(1), rs.getString(2), rs.getString(3)), inst(), sec(c), subjectId).stream().findFirst().orElse(null);
        List<Res> res = jdbc.query("select r.id, r.title, r.resource_type, r.topic, r.link_url, r.file_id, f.file_name, r.teacher_name, r.created_at from tch_resources r left join school_files f on f.id = r.file_id where r.institution_id = ? and r.visibility = 'SCHOOL' and r.section_id = ? and r.subject_id = ? order by r.created_at desc limit 10",
                (rs, n) -> new Res(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5), (Long) rs.getObject(6), rs.getString(7), rs.getString(8), rs.getTimestamp(9).toInstant().toString()), inst(), sec(c), subjectId);
        Object[] sub = jdbc.query("select id, status, note, submitted_at from stu_submissions where student_id = ? and kind = ? and ref_id = ?", (rs, n) -> new Object[] { rs.getLong(1), rs.getString(2), rs.getString(3), rs.getTimestamp(4) }, c.id(), kind, id).stream().findFirst().orElse(null);
        List<FileRef> files = sub == null ? List.of() : jdbc.query("select id, file_name, content_type, size_bytes from stu_submission_files where submission_id = ? order by id", (rs, n) -> new FileRef(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getLong(4)), (Long) sub[0]);
        Sub submission = sub == null ? null : new Sub((String) sub[1], (String) sub[2], stamp((java.sql.Timestamp) sub[3]), files);
        Double pct = it.marks() == null || it.maxMarks() == null || it.maxMarks() <= 0 ? null : round1(it.marks() * 100.0 / it.maxMarks());
        Fb fb = it.marks() == null ? null : new Fb(it.marks(), it.maxMarks(), pct, it.grade(), it.feedback());
        LocalDate due = LocalDate.parse(it.due());
        Integer left = open(it) ? (int) ChronoUnit.DAYS.between(today(), due) : null;
        String lock = it.status().equals("GRADED") ? "This work has been graded." : due.isBefore(today()) ? "The due date has passed. Please contact your teacher." : null;
        String assignedAt = it.assigned();
        List<Step> steps = List.of(new Step("Assigned", assignedAt == null ? null : assignedAt, true), new Step("Submitted", it.submittedAt(), it.status().equals("SUBMITTED") || it.status().equals("GRADED")),
                new Step("Under Review", null, it.status().equals("GRADED")), new Step("Graded", it.marks() == null ? null : it.marks() + " / " + it.maxMarks(), it.status().equals("GRADED")));
        String desc = (String) row[0], instr = (String) row[1];
        return new Detail(it, desc, instr == null || instr.isBlank() ? null : instr, StuService.label(c), stu.yearName(), jdbc.query("select name from terms where institution_id = ? and ? between start_date and end_date order by start_date limit 1", (rs, n) -> rs.getString(1), inst(), Date.valueOf(today())).stream().findFirst().orElse(null),
                teacher, assignedAt, "11:59 PM", left, "PDF, JPG, PNG", (int) (MAX_BYTES / 1024 / 1024), MAX_FILES, row[2] == null ? null : ((Number) row[2]).longValue(), (String) row[3], res, submission, fb, lock == null, lock, steps);
    }

    @Transactional
    public void markRead(Long child, String k, Long id) {
        Child c = stu.pick(child);
        String kind = kindOf(k);
        find(c, kind, id);
        jdbc.update("insert into stu_asg_reads (user_id, kind, ref_id) values (?, ?, ?) on conflict do nothing", uid(), kind, id);
    }

    // ------------------------------------------------------------------ submit

    private static String sniff(byte[] d) {
        if (d.length > 4 && d[0] == '%' && d[1] == 'P' && d[2] == 'D' && d[3] == 'F') return "application/pdf";
        if (d.length > 8 && (d[0] & 0xFF) == 0x89 && d[1] == 'P' && d[2] == 'N' && d[3] == 'G') return "image/png";
        if (d.length > 3 && (d[0] & 0xFF) == 0xFF && (d[1] & 0xFF) == 0xD8 && (d[2] & 0xFF) == 0xFF) return "image/jpeg";
        return null;
    }
    private static String cleanName(String n) {
        String s = n == null ? "file" : n.replace('\\', '/');
        s = s.substring(s.lastIndexOf('/') + 1).replaceAll("[^A-Za-z0-9._ ()-]", "_").trim();
        return s.isEmpty() ? "file" : s.length() > 150 ? s.substring(s.length() - 150) : s;
    }

    /** action DRAFT saves files/note; SUBMIT hands the work in (again, until it is graded or the due date passes). */
    public Detail submit(Long child, String k, Long id, String action, String note, List<Long> remove, List<MultipartFile> files) {
        Child c = stu.pick(child);
        String kind = kindOf(k);
        Item it = find(c, kind, id);
        String act = action == null ? "" : action.trim().toUpperCase();
        if (!act.equals("DRAFT") && !act.equals("SUBMIT")) throw ApiException.badRequest("Choose Save as Draft or Submit.");
        if (it.status().equals("GRADED")) throw ApiException.conflict("This work has already been graded.");
        if (LocalDate.parse(it.due()).isBefore(today())) throw ApiException.conflict("The due date has passed. Please contact your teacher.");
        String n = note == null ? null : note.trim();
        if (n != null && n.length() > 1000) throw ApiException.badRequest("The note is too long (1000 characters).");
        if (n != null && n.isEmpty()) n = null;

        Long sid = jdbc.query("select id from stu_submissions where student_id = ? and kind = ? and ref_id = ?", (rs, x) -> rs.getLong(1), c.id(), kind, id).stream().findFirst().orElse(null);
        if (sid == null) sid = jdbc.queryForObject("insert into stu_submissions (institution_id, student_id, kind, ref_id) values (?, ?, ?, ?) returning id", Long.class, inst(), c.id(), kind, id);
        if (remove != null) for (Long fid : remove) jdbc.update("delete from stu_submission_files where id = ? and submission_id = ?", fid, sid);
        List<MultipartFile> add = files == null ? List.of() : files.stream().filter((f) -> f != null && !f.isEmpty()).toList();
        long have = jdbc.queryForObject("select count(*) from stu_submission_files where submission_id = ?", Long.class, sid);
        if (have + add.size() > MAX_FILES) throw ApiException.badRequest("You can attach up to " + MAX_FILES + " files.");
        for (MultipartFile f : add) {
            byte[] data;
            try { data = f.getBytes(); } catch (IOException e) { throw ApiException.badRequest("A file couldn't be read."); }
            if (data.length > MAX_BYTES) throw ApiException.badRequest("Each file must be 10 MB or smaller.");
            String type = sniff(data);
            if (type == null) throw ApiException.badRequest("Only PDF, JPG and PNG files are allowed.");
            jdbc.update("insert into stu_submission_files (submission_id, institution_id, file_name, content_type, size_bytes, data) values (?, ?, ?, ?, ?, ?)", sid, inst(), cleanName(f.getOriginalFilename()), type, data.length, data);
        }
        long total = jdbc.queryForObject("select count(*) from stu_submission_files where submission_id = ?", Long.class, sid);
        if (act.equals("SUBMIT") && total == 0 && n == null) throw ApiException.badRequest("Attach a file or write a note before submitting.");
        String who = current.principal().email();
        if (act.equals("SUBMIT")) {
            jdbc.update("update stu_submissions set status = 'SUBMITTED', note = ?, submitted_at = now(), submitted_by = ?, updated_at = now() where id = ?", n, who, sid);
            if (kind.equals("ASSIGNMENT")) syncTeacherRow(c, id);
            audit.record("STUDENT_WORK_SUBMITTED", "ASSIGNMENT", id, inst(), c.name() + " submitted \"" + it.title() + "\" from the " + (c.self() ? "student" : "parent") + " portal");
        } else {
            jdbc.update("update stu_submissions set note = ?, updated_at = now() where id = ?", n, sid);
            if (it.status().equals("SUBMITTED")) throw ApiException.conflict("Already submitted. Use Submit to send an updated version.");
        }
        return detail(child, kind, id);
    }

    /** Writes the row the teacher's grading screen counts as "submitted", when the table only needs the usual columns. */
    private void syncTeacherRow(Child c, long assignmentId) {
        Set<String> x = xCols();
        if (!x.contains("assignment_id") || !x.contains("student_id")) return;
        Set<String> required = new HashSet<>(jdbc.query("select column_name from information_schema.columns where table_name = 'school_assignment_submissions' and table_schema = current_schema() and is_nullable = 'NO' and column_default is null", (rs, n) -> rs.getString(1)));
        required.removeAll(Set.of("assignment_id", "student_id", "institution_id", "id"));
        if (!required.isEmpty()) return;
        long have = jdbc.queryForObject("select count(*) from school_assignment_submissions where assignment_id = ? and student_id = ?", Long.class, assignmentId, c.id());
        if (have > 0) return;
        if (x.contains("institution_id")) jdbc.update("insert into school_assignment_submissions (institution_id, assignment_id, student_id) values (?, ?, ?)", inst(), assignmentId, c.id());
        else jdbc.update("insert into school_assignment_submissions (assignment_id, student_id) values (?, ?)", assignmentId, c.id());
    }

    @Transactional(readOnly = true)
    public Object[] file(Long child, Long fileId) {
        Child c = stu.pick(child);
        List<Object[]> r = jdbc.query("select f.file_name, f.content_type, f.data from stu_submission_files f join stu_submissions s on s.id = f.submission_id where f.id = ? and s.student_id = ? and s.institution_id = ?",
                (rs, n) -> new Object[] { rs.getString(1), rs.getString(2), rs.getBytes(3) }, fileId, c.id(), inst());
        if (r.isEmpty()) throw ApiException.notFound("File");
        return r.get(0);
    }
}
