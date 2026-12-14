package com.centram.classzy.school.student;

import java.math.BigDecimal;
import java.sql.Date;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import com.centram.classzy.audit.AuditService;
import com.centram.classzy.common.ApiException;
import com.centram.classzy.common.CurrentUser;
import com.centram.classzy.common.FieldErrorsException;
import com.centram.classzy.school.student.StuDto.Child;
import com.centram.classzy.school.student.StuProfDto.*;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

/**
 * "My Profile" for the student / parent portal. The student or a parent can keep contact, medical, guardian, emergency and document
 * details up to date; the school keeps name, date of birth, class and admission number. Everything is shared with the school admin
 * through the same rows (see StuProfAdminController), and the primary guardian is written back to the student's school record.
 */
@Service
@Transactional
public class StuProfService {
    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private static final Pattern PHONE = Pattern.compile("^[+0-9][0-9 ()\\-]{5,19}$");
    private static final Pattern EMAIL = Pattern.compile("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$");
    private static final Set<String> BLOOD = Set.of("A+", "A-", "B+", "B-", "AB+", "AB-", "O+", "O-");
    public static final List<String> CATEGORIES = List.of("Identity", "Admission", "Academic", "Medical", "Parent / Guardian", "Consent", "Other");
    private static final long MAX_FILE = 5L * 1024 * 1024;
    private static final Set<String> DOC_EXT = Set.of("pdf", "png", "jpg", "jpeg");

    /** key (as the page sends it), column, max length, kind: T text, E e-mail, P phone, B blood group, H height, W weight */
    private record Spec(String key, String col, int max, char kind, String label) {}
    private static final List<Spec> PERSONAL = List.of(
            new Spec("preferredName", "preferred_name", 100, 'T', "Preferred name"), new Spec("middleName", "middle_name", 100, 'T', "Middle name"),
            new Spec("nationality", "nationality", 60, 'T', "Nationality"), new Spec("motherTongue", "mother_tongue", 60, 'T', "Mother tongue"),
            new Spec("languages", "languages", 200, 'T', "Languages"), new Spec("bloodGroup", "blood_group", 5, 'B', "Blood group"),
            new Spec("birthCertNo", "birth_cert_no", 60, 'T', "Birth certificate no"), new Spec("nationalId", "national_id", 60, 'T', "National ID / passport no"),
            new Spec("house", "house", 60, 'T', "House"), new Spec("email", "email", 200, 'E', "E-mail"), new Spec("mobile", "mobile", 20, 'P', "Mobile"),
            new Spec("addr1", "addr1", 200, 'T', "Address line 1"), new Spec("addr2", "addr2", 200, 'T', "Address line 2"), new Spec("city", "city", 100, 'T', "City"),
            new Spec("state", "state", 100, 'T', "State"), new Spec("country", "country", 100, 'T', "Country"), new Spec("postal", "postal", 12, 'T', "Postal code"));
    private static final List<Spec> MEDICAL = List.of(
            new Spec("bloodGroup", "blood_group", 5, 'B', "Blood group"), new Spec("heightCm", "height_cm", 0, 'H', "Height"), new Spec("weightKg", "weight_kg", 0, 'W', "Weight"),
            new Spec("allergies", "allergies", 300, 'T', "Allergies"), new Spec("allergyDetails", "allergy_details", 500, 'T', "Allergy details"),
            new Spec("conditions", "conditions", 500, 'T', "Medical conditions"), new Spec("medication", "medication", 500, 'T', "Current medication"),
            new Spec("dietary", "dietary", 300, 'T', "Dietary restrictions"), new Spec("disabilities", "disabilities", 300, 'T', "Physical disabilities / support needs"),
            new Spec("learningSupport", "learning_support", 300, 'T', "Learning support"), new Spec("doctorName", "doctor_name", 120, 'T', "Doctor name"),
            new Spec("doctorPhone", "doctor_phone", 20, 'P', "Doctor contact number"), new Spec("hospital", "hospital", 160, 'T', "Hospital name"),
            new Spec("vaccination", "vaccination", 100, 'T', "Vaccination status"), new Spec("insuranceProvider", "insurance_provider", 120, 'T', "Insurance provider"),
            new Spec("policyNo", "policy_no", 60, 'T', "Policy number"));
    /** Fields that count towards "profile completion". */
    private static final List<String> NEEDED = List.of("nationality", "motherTongue", "bloodGroup", "mobile", "addr1", "city", "state", "country", "postal", "heightCm", "weightKg", "doctorName", "doctorPhone", "hospital", "vaccination");

    private final JdbcTemplate jdbc;
    private final CurrentUser current;
    private final AuditService audit;
    private final StuService stu;

    public StuProfService(JdbcTemplate jdbc, CurrentUser current, AuditService audit, StuService stu) { this.jdbc = jdbc; this.current = current; this.audit = audit; this.stu = stu; }

    private long inst() { return current.institutionId(); }
    private String who() { return current.principal().email(); }
    private static String clip(String s, int max) { if (s == null) return null; String t = s.trim(); return t.isEmpty() ? null : (t.length() > max ? t.substring(0, max) : t); }
    private long count(String sql, Object... a) { Long n = jdbc.queryForObject(sql, Long.class, a); return n == null ? 0 : n; }
    private static LocalDate today() { return LocalDate.now(IST); }
    private static String day(Date d) { return d == null ? null : d.toLocalDate().toString(); }

    // ------------------------------------------------------------------ read

    /** Student or parent: the child they are viewing. */
    public View view(Long child) { Child c = stu.pick(child); seed(c.id()); return build(c); }

    /** School admin: any student of this institution. */
    public View adminView(Long studentId) {
        if (count("select count(*) from students where id = ? and institution_id = ?", studentId, inst()) == 0) throw ApiException.notFound("Student");
        List<Child> k = jdbc.query("select st.id, st.full_name, st.admission_no, st.section_id, st.school_class_id, c.name, s.name, false from students st left join school_classes c on c.id = st.school_class_id left join sections s on s.id = st.section_id where st.id = ?",
                (rs, n) -> new Child(rs.getLong(1), rs.getString(2), rs.getString(3), (Long) rs.getObject(4), (Long) rs.getObject(5), rs.getString(6), rs.getString(7), false), studentId);
        seed(studentId);
        return build(k.get(0));
    }

    /** First visit: copy the guardian the school already has, so there is something to edit. */
    private void seed(long studentId) {
        jdbc.update("insert into stu_profile (student_id, institution_id) select id, institution_id from students where id = ? on conflict do nothing", studentId);
        if (count("select count(*) from stu_guardians where student_id = ?", studentId) > 0) return;
        List<Map<String, Object>> r = jdbc.queryForList("select guardian_name, guardian_relation, guardian_phone, guardian_email from students where id = ?", studentId);
        if (r.isEmpty() || r.get(0).get("guardian_name") == null || r.get(0).get("guardian_name").toString().isBlank()) return;
        Map<String, Object> g = r.get(0);
        String rel = g.get("guardian_relation") == null ? "Guardian" : titled(g.get("guardian_relation").toString());
        jdbc.update("insert into stu_guardians (institution_id, student_id, name, relation, is_primary, mobile, email) values (?, ?, ?, ?, true, ?, ?)", inst(), studentId, clip(g.get("guardian_name").toString(), 160), rel,
                g.get("guardian_phone") == null ? null : clip(g.get("guardian_phone").toString(), 20), g.get("guardian_email") == null ? null : clip(g.get("guardian_email").toString(), 200));
    }

    private static String titled(String s) { String t = s.trim().replace('_', ' ').toLowerCase(); return t.isEmpty() ? "Guardian" : Character.toUpperCase(t.charAt(0)) + t.substring(1); }

    private View build(Child c) {
        Map<String, Object> st = jdbc.queryForList("select * from students where id = ?", c.id()).stream().findFirst().orElse(Map.of());
        Map<String, Object> pr = jdbc.queryForList("select * from stu_profile where student_id = ?", c.id()).stream().findFirst().orElse(Map.of());
        Map<String, String> personal = new LinkedHashMap<>(), medical = new LinkedHashMap<>();
        for (Spec s : PERSONAL) personal.put(s.key(), nz(text(pr.get(s.col()))));
        for (Spec s : MEDICAL) medical.put(s.key(), nz(text(pr.get(s.col()))));
        // fall back to what the school already knows
        fill(personal, "nationality", StuService.val(st, "nationality"));
        fill(personal, "bloodGroup", StuService.val(st, "blood_group"));
        fill(personal, "addr1", StuService.val(st, "address", "address_line1", "address_line_1"));
        fill(personal, "city", StuService.val(st, "city"));
        fill(personal, "state", StuService.val(st, "state"));
        fill(personal, "postal", StuService.val(st, "pin_code", "pincode", "postal_code"));
        fill(personal, "email", StuService.val(st, "email"));
        fill(personal, "mobile", StuService.val(st, "phone", "mobile"));
        fill(personal, "house", StuService.val(st, "house"));
        medical.put("bloodGroup", personal.get("bloodGroup"));
        fill(medical, "allergies", StuService.val(st, "allergies"));
        fill(medical, "conditions", StuService.val(st, "medical_conditions", "medical_info", "medical_notes"));
        String full = c.name() == null ? "" : c.name().trim();
        int sp = full.indexOf(' ');
        String dob = dobText(st);
        Object gender = st.get("gender");
        String teacher = jdbc.query("select t.full_name from sections s join teachers t on t.id = s.teacher_id where s.id = ?", (rs, n) -> rs.getString(1), c.sectionId() == null ? 0L : c.sectionId()).stream().findFirst().orElse(null);
        int min = jdbc.query("select min_attendance_pct from attendance_settings where institution_id = ?", (rs, n) -> rs.getInt(1), inst()).stream().findFirst().orElse(75);
        String adm = StuService.val(st, "joining_date", "admission_date");
        School school = new School(full, sp < 0 ? full : full.substring(0, sp), sp < 0 ? "" : full.substring(sp + 1).trim(), c.admissionNo(), dob, gender == null ? null : titled(gender.toString()), StuService.label(c),
                StuService.val(st, "roll_no", "roll_number"), teacher, adm, stu.attendancePct(c), min, stu.yearName(), stu.schoolName());
        List<Guardian> guardians = jdbc.query("select id, name, relation, is_primary, mobile, email, occupation, organization, work_phone, address, pickup, acad_notif, fee_notif from stu_guardians where student_id = ? order by is_primary desc, id",
                (rs, n) -> new Guardian(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getBoolean(4), rs.getString(5), rs.getString(6), rs.getString(7), rs.getString(8), rs.getString(9), rs.getString(10), rs.getBoolean(11), rs.getBoolean(12), rs.getBoolean(13)), c.id());
        List<Emergency> emergency = jdbc.query("select id, name, relation, priority, mobile, alt_mobile, email, address, pickup, medical, availability from stu_emergency where student_id = ? order by priority",
                (rs, n) -> new Emergency(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getInt(4), rs.getString(5), rs.getString(6), rs.getString(7), rs.getString(8), rs.getBoolean(9), rs.getBoolean(10), rs.getString(11)), c.id());
        LocalDate t = today();
        List<Doc> docs = jdbc.query("select d.id, d.name, d.category, d.uploaded_at, d.expiry_date, d.status, f.file_name, f.size_bytes from stu_docs d join school_files f on f.id = d.file_id where d.student_id = ? order by d.uploaded_at desc, d.id desc",
                (rs, n) -> {
                    LocalDate exp = rs.getDate(5) == null ? null : rs.getDate(5).toLocalDate();
                    String status = exp != null && exp.isBefore(t) ? "EXPIRED" : rs.getString(6);
                    return new Doc(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getTimestamp(4).toLocalDateTime().toLocalDate().toString(), exp == null ? null : exp.toString(), status, rs.getString(7), rs.getLong(8), !"VERIFIED".equals(rs.getString(6)));
                }, c.id());
        int filled = 0;
        for (String k : NEEDED) if (!nz(personal.getOrDefault(k, medical.get(k))).isEmpty()) filled++;
        if (!guardians.isEmpty()) filled++;
        if (!emergency.isEmpty()) filled++;
        int completion = (int) Math.round(filled * 100.0 / (NEEDED.size() + 2));
        Object photo = pr.get("photo_file_id");
        return new View(c, school, personal, medical, guardians, emergency, docs, CATEGORIES, photo != null, completion, pr.get("updated_at") == null ? null : pr.get("updated_at").toString(), text(pr.get("updated_by")));
    }

    private static String text(Object o) { return o == null ? null : o.toString(); }
    private static String nz(String s) { return s == null ? "" : s; }
    private static void fill(Map<String, String> m, String k, String v) { if (nz(m.get(k)).isEmpty() && v != null) m.put(k, v); }
    private static String dobText(Map<String, Object> st) {
        for (String k : new String[] { "dob", "date_of_birth", "birth_date" }) { Object v = st.get(k); if (v instanceof Date d) return d.toLocalDate().toString(); if (v != null) return v.toString(); }
        return null;
    }

    // ------------------------------------------------------------------ save personal / medical

    public View savePersonal(Long child, Map<String, String> body) { Child c = stu.pick(child); save(c, body, PERSONAL, "personal"); return build(c); }
    public View saveMedical(Long child, Map<String, String> body) { Child c = stu.pick(child); save(c, body, MEDICAL, "medical"); return build(c); }

    private void save(Child c, Map<String, String> body, List<Spec> specs, String part) {
        seed(c.id());
        Map<String, String> errors = new LinkedHashMap<>();
        List<String> sets = new ArrayList<>();
        List<Object> args = new ArrayList<>();
        for (Spec s : specs) {
            if (!body.containsKey(s.key())) continue;
            String v = clip(body.get(s.key()), s.max() == 0 ? 20 : s.max() + 1);
            Object bound = v;
            if (v != null) {
                switch (s.kind()) {
                    case 'E' -> { if (!EMAIL.matcher(v).matches()) errors.put(s.key(), "Enter a valid e-mail address."); }
                    case 'P' -> { if (!PHONE.matcher(v).matches()) errors.put(s.key(), "Enter a valid phone number."); }
                    case 'B' -> { v = v.toUpperCase(); bound = v; if (!BLOOD.contains(v)) errors.put(s.key(), "Choose a valid blood group."); }
                    case 'H', 'W' -> {
                        try {
                            BigDecimal n = new BigDecimal(v);
                            boolean h = s.kind() == 'H';
                            if (n.compareTo(BigDecimal.valueOf(h ? 30 : 3)) < 0 || n.compareTo(BigDecimal.valueOf(h ? 250 : 250)) > 0) errors.put(s.key(), h ? "Height should be between 30 and 250 cm." : "Weight should be between 3 and 250 kg.");
                            bound = n;
                        } catch (NumberFormatException e) { errors.put(s.key(), "Enter a number."); }
                    }
                    default -> { if (v.length() > s.max()) errors.put(s.key(), "Up to " + s.max() + " characters."); }
                }
            }
            sets.add(s.col() + " = ?");
            args.add(bound);
        }
        if (!errors.isEmpty()) throw new FieldErrorsException(errors);
        if (sets.isEmpty()) return;
        sets.add("updated_by = ?"); args.add(who());
        sets.add("updated_at = now()");
        args.add(c.id());
        jdbc.update("update stu_profile set " + String.join(", ", sets) + " where student_id = ?", args.toArray());
        audit.record("STUDENT_PROFILE_UPDATED", "STUDENT", c.id(), inst(), "Student " + part + " details updated for " + c.name() + " from the " + (c.self() ? "student" : "parent") + " portal");
    }

    // ------------------------------------------------------------------ guardians

    private void syncSchoolRecord(long studentId) {
        List<Guardian> p = jdbc.query("select id, name, relation, is_primary, mobile, email, occupation, organization, work_phone, address, pickup, acad_notif, fee_notif from stu_guardians where student_id = ? and is_primary",
                (rs, n) -> new Guardian(rs.getLong(1), rs.getString(2), rs.getString(3), true, rs.getString(5), rs.getString(6), null, null, null, null, false, false, false), studentId);
        if (p.isEmpty()) return;
        Guardian g = p.get(0);
        // the school's own record keeps the primary guardian's name and contact details
        jdbc.update("update students set guardian_name = ?, guardian_phone = ?, guardian_email = ? where id = ?", clip(g.name(), 150), g.mobile() == null ? null : clip(g.mobile(), 20), g.email(), studentId);
    }

    private Map<String, String> checkGuardian(GuardianBody b) {
        Map<String, String> e = new LinkedHashMap<>();
        if (clip(b.name(), 160) == null) e.put("name", "Required.");
        if (clip(b.relation(), 40) == null) e.put("relation", "Required.");
        String mob = clip(b.mobile(), 20);
        if (mob == null) e.put("mobile", "Required."); else if (!PHONE.matcher(mob).matches()) e.put("mobile", "Enter a valid phone number.");
        String em = clip(b.email(), 200);
        if (em != null && !EMAIL.matcher(em).matches()) e.put("email", "Enter a valid e-mail address.");
        String wp = clip(b.workPhone(), 20);
        if (wp != null && !PHONE.matcher(wp).matches()) e.put("workPhone", "Enter a valid phone number.");
        return e;
    }

    public View addGuardian(Long child, GuardianBody b) {
        Child c = stu.pick(child);
        seed(c.id());
        Map<String, String> e = checkGuardian(b);
        if (count("select count(*) from stu_guardians where student_id = ?", c.id()) >= 4) e.put("name", "Up to 4 guardians can be added.");
        if (!e.isEmpty()) throw new FieldErrorsException(e);
        boolean first = count("select count(*) from stu_guardians where student_id = ?", c.id()) == 0;
        boolean primary = first || Boolean.TRUE.equals(b.primary());
        if (primary) jdbc.update("update stu_guardians set is_primary = false where student_id = ?", c.id());
        Long id = jdbc.queryForObject("insert into stu_guardians (institution_id, student_id, name, relation, is_primary, mobile, email, occupation, organization, work_phone, address, pickup, acad_notif, fee_notif) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) returning id", Long.class,
                inst(), c.id(), clip(b.name(), 160), clip(b.relation(), 40), primary, clip(b.mobile(), 20), clip(b.email(), 200), clip(b.occupation(), 120), clip(b.organization(), 160), clip(b.workPhone(), 20), clip(b.address(), 300),
                Boolean.TRUE.equals(b.pickup()), !Boolean.FALSE.equals(b.acadNotif()), !Boolean.FALSE.equals(b.feeNotif()));
        if (primary) syncSchoolRecord(c.id());
        audit.record("STUDENT_GUARDIAN_ADDED", "STUDENT", c.id(), inst(), "Guardian " + clip(b.name(), 160) + " added for " + c.name() + " (record " + id + ")");
        return build(c);
    }

    public View updateGuardian(Long child, Long id, GuardianBody b) {
        Child c = stu.pick(child);
        if (count("select count(*) from stu_guardians where id = ? and student_id = ?", id, c.id()) == 0) throw ApiException.notFound("Guardian");
        Map<String, String> e = checkGuardian(b);
        if (!e.isEmpty()) throw new FieldErrorsException(e);
        boolean makePrimary = Boolean.TRUE.equals(b.primary());
        if (makePrimary) jdbc.update("update stu_guardians set is_primary = false where student_id = ?", c.id());
        jdbc.update("update stu_guardians set name = ?, relation = ?, mobile = ?, email = ?, occupation = ?, organization = ?, work_phone = ?, address = ?, pickup = ?, acad_notif = ?, fee_notif = ?, is_primary = (is_primary or ?) where id = ?",
                clip(b.name(), 160), clip(b.relation(), 40), clip(b.mobile(), 20), clip(b.email(), 200), clip(b.occupation(), 120), clip(b.organization(), 160), clip(b.workPhone(), 20), clip(b.address(), 300),
                Boolean.TRUE.equals(b.pickup()), !Boolean.FALSE.equals(b.acadNotif()), !Boolean.FALSE.equals(b.feeNotif()), makePrimary, id);
        syncSchoolRecord(c.id());
        audit.record("STUDENT_GUARDIAN_UPDATED", "STUDENT", c.id(), inst(), "Guardian details updated for " + c.name() + " (record " + id + ")");
        return build(c);
    }

    public View deleteGuardian(Long child, Long id) {
        Child c = stu.pick(child);
        List<Boolean> p = jdbc.query("select is_primary from stu_guardians where id = ? and student_id = ?", (rs, n) -> rs.getBoolean(1), id, c.id());
        if (p.isEmpty()) throw ApiException.notFound("Guardian");
        if (count("select count(*) from stu_guardians where student_id = ?", c.id()) <= 1) throw ApiException.conflict("The school needs at least one guardian on record. Add another one first, or edit this one.");
        jdbc.update("delete from stu_guardians where id = ?", id);
        if (p.get(0)) { jdbc.update("update stu_guardians set is_primary = true where id = (select min(id) from stu_guardians where student_id = ?)", c.id()); syncSchoolRecord(c.id()); }
        audit.record("STUDENT_GUARDIAN_REMOVED", "STUDENT", c.id(), inst(), "Guardian removed for " + c.name() + " (record " + id + ")");
        return build(c);
    }

    // ------------------------------------------------------------------ emergency contacts

    private Map<String, String> checkEmergency(EmergencyBody b, long studentId, Long selfId) {
        Map<String, String> e = new LinkedHashMap<>();
        if (clip(b.name(), 160) == null) e.put("name", "Required.");
        if (clip(b.relation(), 40) == null) e.put("relation", "Required.");
        String mob = clip(b.mobile(), 20);
        if (mob == null) e.put("mobile", "Required."); else if (!PHONE.matcher(mob).matches()) e.put("mobile", "Enter a valid phone number.");
        String alt = clip(b.altMobile(), 20);
        if (alt != null && !PHONE.matcher(alt).matches()) e.put("altMobile", "Enter a valid phone number.");
        String em = clip(b.email(), 200);
        if (em != null && !EMAIL.matcher(em).matches()) e.put("email", "Enter a valid e-mail address.");
        if (b.priority() == null || b.priority() < 1 || b.priority() > 5) e.put("priority", "Choose a priority from 1 to 5.");
        else if (count("select count(*) from stu_emergency where student_id = ? and priority = ? and id <> ?", studentId, b.priority(), selfId == null ? 0L : selfId) > 0) e.put("priority", "Another contact already has this priority.");
        return e;
    }

    public View addEmergency(Long child, EmergencyBody b) {
        Child c = stu.pick(child);
        Map<String, String> e = checkEmergency(b, c.id(), null);
        if (count("select count(*) from stu_emergency where student_id = ?", c.id()) >= 5) e.put("name", "Up to 5 emergency contacts can be added.");
        if (!e.isEmpty()) throw new FieldErrorsException(e);
        Long id = jdbc.queryForObject("insert into stu_emergency (institution_id, student_id, name, relation, priority, mobile, alt_mobile, email, address, pickup, medical, availability) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) returning id", Long.class,
                inst(), c.id(), clip(b.name(), 160), clip(b.relation(), 40), b.priority(), clip(b.mobile(), 20), clip(b.altMobile(), 20), clip(b.email(), 200), clip(b.address(), 300), Boolean.TRUE.equals(b.pickup()), Boolean.TRUE.equals(b.medical()), clip(b.availability(), 100));
        audit.record("STUDENT_EMERGENCY_ADDED", "STUDENT", c.id(), inst(), "Emergency contact added for " + c.name() + " (record " + id + ")");
        return build(c);
    }

    public View updateEmergency(Long child, Long id, EmergencyBody b) {
        Child c = stu.pick(child);
        if (count("select count(*) from stu_emergency where id = ? and student_id = ?", id, c.id()) == 0) throw ApiException.notFound("Emergency contact");
        Map<String, String> e = checkEmergency(b, c.id(), id);
        if (!e.isEmpty()) throw new FieldErrorsException(e);
        jdbc.update("update stu_emergency set name = ?, relation = ?, priority = ?, mobile = ?, alt_mobile = ?, email = ?, address = ?, pickup = ?, medical = ?, availability = ? where id = ?",
                clip(b.name(), 160), clip(b.relation(), 40), b.priority(), clip(b.mobile(), 20), clip(b.altMobile(), 20), clip(b.email(), 200), clip(b.address(), 300), Boolean.TRUE.equals(b.pickup()), Boolean.TRUE.equals(b.medical()), clip(b.availability(), 100), id);
        audit.record("STUDENT_EMERGENCY_UPDATED", "STUDENT", c.id(), inst(), "Emergency contact updated for " + c.name() + " (record " + id + ")");
        return build(c);
    }

    public View deleteEmergency(Long child, Long id) {
        Child c = stu.pick(child);
        if (jdbc.update("delete from stu_emergency where id = ? and student_id = ?", id, c.id()) == 0) throw ApiException.notFound("Emergency contact");
        audit.record("STUDENT_EMERGENCY_REMOVED", "STUDENT", c.id(), inst(), "Emergency contact removed for " + c.name() + " (record " + id + ")");
        return build(c);
    }

    // ------------------------------------------------------------------ files: photo and documents

    private long storeFile(MultipartFile file, Set<String> exts, long max, String what) {
        if (file == null || file.isEmpty()) throw ApiException.badRequest("Choose a file first.");
        if (file.getSize() > max) throw ApiException.badRequest(what + " can be up to " + (max / 1024 / 1024) + " MB.");
        String name = clip(file.getOriginalFilename(), 200);
        if (name == null) name = "file";
        name = name.replace("\\", "/");
        name = name.substring(name.lastIndexOf('/') + 1);
        String ext = name.contains(".") ? name.substring(name.lastIndexOf('.') + 1).toLowerCase() : "";
        if (!exts.contains(ext)) throw ApiException.badRequest("Allowed file types: " + String.join(", ", exts.stream().sorted().toList()) + ".");
        String ct = ext.equals("pdf") ? "application/pdf" : ext.equals("png") ? "image/png" : "image/jpeg";
        byte[] data;
        try { data = file.getBytes(); } catch (java.io.IOException e) { throw ApiException.badRequest("That file couldn't be read."); }
        Long id = jdbc.queryForObject("insert into school_files (institution_id, file_name, content_type, size_bytes, data, uploaded_by) values (?, ?, ?, ?, ?, ?) returning id", Long.class, inst(), name, ct, (long) data.length, data, who());
        return id;
    }

    public View setPhoto(Long child, MultipartFile file) {
        Child c = stu.pick(child);
        seed(c.id());
        long f = storeFile(file, Set.of("png", "jpg", "jpeg"), 2L * 1024 * 1024, "A photo");
        jdbc.update("update stu_profile set photo_file_id = ?, updated_by = ?, updated_at = now() where student_id = ?", f, who(), c.id());
        audit.record("STUDENT_PHOTO_UPDATED", "STUDENT", c.id(), inst(), "Profile photo changed for " + c.name());
        return build(c);
    }

    @Transactional(readOnly = true)
    public Object[] photo(Long child) { return photoOf(stu.pick(child).id()); }
    @Transactional(readOnly = true)
    public Object[] adminPhoto(Long studentId) { return photoOf(studentId); }

    private Object[] photoOf(long studentId) {
        List<Object[]> r = jdbc.query("select f.file_name, f.content_type, f.data from stu_profile p join school_files f on f.id = p.photo_file_id where p.student_id = ? and p.institution_id = ?", (rs, n) -> new Object[] { rs.getString(1), rs.getString(2), rs.getBytes(3) }, studentId, inst());
        if (r.isEmpty()) throw ApiException.notFound("Photo");
        return r.get(0);
    }

    public View addDocument(Long child, String name, String category, String expiry, MultipartFile file) {
        Child c = stu.pick(child);
        Map<String, String> e = new LinkedHashMap<>();
        String n = clip(name, 160);
        if (n == null) e.put("name", "Give the document a name.");
        if (category == null || !CATEGORIES.contains(category)) e.put("category", "Choose a category.");
        LocalDate exp = null;
        if (expiry != null && !expiry.isBlank()) { try { exp = LocalDate.parse(expiry.trim()); } catch (DateTimeParseException x) { e.put("expiry", "Pick a valid date."); } }
        if (!e.isEmpty()) throw new FieldErrorsException(e);
        if (count("select count(*) from stu_docs where student_id = ?", c.id()) >= 30) throw ApiException.conflict("Up to 30 documents can be kept. Remove one that is no longer needed.");
        long f = storeFile(file, DOC_EXT, MAX_FILE, "A document");
        Long id = jdbc.queryForObject("insert into stu_docs (institution_id, student_id, name, category, file_id, expiry_date, uploaded_by) values (?, ?, ?, ?, ?, ?, ?) returning id", Long.class, inst(), c.id(), n, category, f, exp == null ? null : Date.valueOf(exp), who());
        audit.record("STUDENT_DOCUMENT_UPLOADED", "STUDENT", c.id(), inst(), "Document '" + n + "' uploaded for " + c.name() + " (record " + id + ") - waiting for school verification");
        return build(c);
    }

    public View deleteDocument(Long child, Long id) {
        Child c = stu.pick(child);
        List<String> st = jdbc.query("select status from stu_docs where id = ? and student_id = ?", (rs, n) -> rs.getString(1), id, c.id());
        if (st.isEmpty()) throw ApiException.notFound("Document");
        if ("VERIFIED".equals(st.get(0))) throw ApiException.conflict("A verified document can only be removed by the school office.");
        jdbc.update("delete from stu_docs where id = ?", id);
        audit.record("STUDENT_DOCUMENT_REMOVED", "STUDENT", c.id(), inst(), "Document removed for " + c.name() + " (record " + id + ")");
        return build(c);
    }

    @Transactional(readOnly = true)
    public Object[] documentFile(Long child, Long id) { return docOf(stu.pick(child).id(), id); }
    @Transactional(readOnly = true)
    public Object[] adminDocumentFile(Long docId) {
        List<Long> s = jdbc.query("select student_id from stu_docs where id = ? and institution_id = ?", (rs, n) -> rs.getLong(1), docId, inst());
        if (s.isEmpty()) throw ApiException.notFound("Document");
        return docOf(s.get(0), docId);
    }
    private Object[] docOf(long studentId, long id) {
        List<Object[]> r = jdbc.query("select f.file_name, f.content_type, f.data from stu_docs d join school_files f on f.id = d.file_id where d.id = ? and d.student_id = ? and d.institution_id = ?", (rs, n) -> new Object[] { rs.getString(1), rs.getString(2), rs.getBytes(3) }, id, studentId, inst());
        if (r.isEmpty()) throw ApiException.notFound("Document");
        return r.get(0);
    }

    /** School admin: mark a document verified, rejected, or back to pending. */
    public Map<String, Object> review(Long docId, String status) {
        String s = status == null ? "" : status.trim().toUpperCase();
        if (!Set.of("VERIFIED", "REJECTED", "PENDING").contains(s)) throw ApiException.badRequest("Choose Verified, Rejected or Pending.");
        List<Object[]> d = jdbc.query("select student_id, name from stu_docs where id = ? and institution_id = ?", (rs, n) -> new Object[] { rs.getLong(1), rs.getString(2) }, docId, inst());
        if (d.isEmpty()) throw ApiException.notFound("Document");
        jdbc.update("update stu_docs set status = ?, reviewed_by = ?, reviewed_at = now() where id = ?", s, who(), docId);
        audit.record("STUDENT_DOCUMENT_REVIEWED", "STUDENT", (Long) d.get(0)[0], inst(), "Document '" + d.get(0)[1] + "' marked " + s.toLowerCase());
        return Map.of("id", docId, "status", s);
    }
}
