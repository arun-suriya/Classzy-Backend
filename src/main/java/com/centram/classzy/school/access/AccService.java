package com.centram.classzy.school.access;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import com.centram.classzy.audit.AuditService;
import com.centram.classzy.common.ApiException;
import com.centram.classzy.common.CurrentUser;
import com.centram.classzy.common.FieldErrorsException;
import com.centram.classzy.school.access.AccDto.*;
import com.centram.classzy.usermgmt.PasswordPolicy;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * School-admin side of sign-in accounts. Creates, resets and disables the login of a staff member, a student or a student's
 * parent, always inside the admin's own school, and keeps the record linked to the account so Super Admin > Users shows it.
 */
@Service
@Transactional
public class AccService {

    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");
    private static final Set<String> STAFF_ROLES = Set.of("LIBRARIAN", "TRANSPORT_STAFF", "ACCOUNTANT");

    private final JdbcTemplate jdbc;
    private final CurrentUser current;
    private final AuditService audit;
    private final PasswordEncoder encoder;
    private final PasswordPolicy policy;

    public AccService(JdbcTemplate jdbc, CurrentUser current, AuditService audit, PasswordEncoder encoder, PasswordPolicy policy) {
        this.jdbc = jdbc; this.current = current; this.audit = audit; this.encoder = encoder; this.policy = policy;
    }

    private long inst() { return current.institutionId(); }

    /** The person a login belongs to. */
    private record Target(String slot, long id, String name, Long userId, String email, String phone, boolean teaching) {}

    private Target target(String slotRaw, long id) {
        String slot = slotRaw == null ? "" : slotRaw.toUpperCase(Locale.ROOT);
        List<Target> t = switch (slot) {
            case "STAFF" -> jdbc.query("select id, full_name, user_id, email, phone, staff_type from teachers where id = ? and institution_id = ?",
                    (rs, n) -> new Target("STAFF", rs.getLong(1), rs.getString(2), (Long) rs.getObject(3), rs.getString(4), rs.getString(5), "TEACHING".equals(rs.getString(6))), id, inst());
            case "STUDENT" -> jdbc.query("select id, full_name, user_id from students where id = ? and institution_id = ?",
                    (rs, n) -> new Target("STUDENT", rs.getLong(1), rs.getString(2), (Long) rs.getObject(3), null, null, false), id, inst());
            case "PARENT" -> jdbc.query("select id, coalesce(nullif(trim(guardian_name), ''), 'Parent of ' || full_name), parent_user_id, guardian_email, guardian_phone from students where id = ? and institution_id = ?",
                    (rs, n) -> new Target("PARENT", rs.getLong(1), rs.getString(2), (Long) rs.getObject(3), rs.getString(4), rs.getString(5), false), id, inst());
            default -> throw ApiException.badRequest("Choose staff, student or parent.");
        };
        if (t.isEmpty()) throw ApiException.notFound(slot.equals("STAFF") ? "Staff member" : "Student");
        return t.get(0);
    }

    private record Acct(long id, String email, boolean active, String role) {}

    private Acct account(Long userId) {
        if (userId == null) return null;
        return jdbc.query("select id, email, active, role from users where id = ? and institution_id = ?", (rs, n) -> new Acct(rs.getLong(1), rs.getString(2), rs.getBoolean(3), rs.getString(4)), userId, inst())
                .stream().findFirst().orElse(null);
    }

    private Slot slot(Target t) {
        Acct a = account(t.userId());
        String state = a == null ? "NONE" : a.active() ? "ACTIVE" : "DISABLED";
        boolean can = a != null && "TEACHER".equals(a.role());
        String label = switch (t.slot()) { case "STAFF" -> t.teaching() ? "Teacher login" : "Staff login"; case "STUDENT" -> "Student login"; default -> "Parent login"; };
        String note = null;
        if (a == null) note = switch (t.slot()) {
            case "STAFF" -> t.email() == null ? "Add a work e-mail to this staff member first." : null;
            case "PARENT" -> t.email() == null ? "No guardian e-mail on the student record; enter one below." : null;
            default -> null;
        };
        else if (!can) note = "Account created. The " + (t.slot().equals("STAFF") ? "staff" : t.slot().toLowerCase(Locale.ROOT)) + " portal isn't available yet, so this account can't sign in until it is.";
        int shared = 0;
        if (t.slot().equals("PARENT") && t.userId() != null) shared = (int) count("select count(*) from students where institution_id = ? and parent_user_id = ?", inst(), t.userId());
        List<String> roles = t.slot().equals("STAFF") && !t.teaching() ? List.copyOf(STAFF_ROLES.stream().sorted().toList()) : List.of();
        return new Slot(t.slot(), label, t.name(), state, t.userId(), a == null ? null : a.email(), t.email(), can, note, roles, shared);
    }

    private long count(String sql, Object... a) { Long n = jdbc.queryForObject(sql, Long.class, a); return n == null ? 0 : n; }

    // ------------------------------------------------------------------ reads

    @Transactional(readOnly = true)
    public List<Slot> slots(String kind, long id) {
        String k = kind == null ? "" : kind.toLowerCase(Locale.ROOT);
        if (k.equals("staff")) return List.of(slot(target("STAFF", id)));
        if (k.equals("student")) return List.of(slot(target("STUDENT", id)), slot(target("PARENT", id)));
        throw ApiException.badRequest("Choose staff or student.");
    }

    /** Login state of everyone of a kind in the school, for the "Login" column of the lists. */
    @Transactional(readOnly = true)
    public List<LoginRow> states(String kind) {
        String k = kind == null ? "" : kind.toLowerCase(Locale.ROOT);
        if (k.equals("staff")) {
            return jdbc.query("select t.id, case when u.id is null then 'NONE' when u.active then 'ACTIVE' else 'DISABLED' end from teachers t left join users u on u.id = t.user_id where t.institution_id = ?",
                    (rs, n) -> new LoginRow(rs.getLong(1), rs.getString(2), null), inst());
        }
        if (k.equals("student")) {
            return jdbc.query("select s.id, case when u.id is null then 'NONE' when u.active then 'ACTIVE' else 'DISABLED' end, case when p.id is null then 'NONE' when p.active then 'ACTIVE' else 'DISABLED' end"
                    + " from students s left join users u on u.id = s.user_id left join users p on p.id = s.parent_user_id where s.institution_id = ?",
                    (rs, n) -> new LoginRow(rs.getLong(1), rs.getString(2), rs.getString(3)), inst());
        }
        throw ApiException.badRequest("Choose staff or student.");
    }

    // ------------------------------------------------------------------ writes

    public Issued create(String slotRaw, long id, CreateBody b) {
        Target t = target(slotRaw, id);
        if (account(t.userId()) != null) throw ApiException.conflict("This person already has a login.");
        Map<String, String> err = new LinkedHashMap<>();
        String email = b.email() == null ? "" : b.email().trim().toLowerCase(Locale.ROOT);
        if (email.isEmpty()) err.put("email", "Required.");
        else if (email.length() > 200 || !EMAIL.matcher(email).matches()) err.put("email", "Enter a valid e-mail address.");
        String userType, role, roleCode;
        switch (t.slot()) {
            case "STAFF" -> {
                if (t.teaching()) { userType = "TEACHER"; role = "TEACHER"; roleCode = "TEACHER"; }
                else {
                    userType = "STAFF"; role = "STAFF"; roleCode = b.roleCode() == null ? "" : b.roleCode().trim().toUpperCase(Locale.ROOT);
                    if (!STAFF_ROLES.contains(roleCode)) err.put("roleCode", "Choose the staff member's role.");
                }
            }
            case "STUDENT" -> { userType = "STUDENT"; role = "STUDENT"; roleCode = "STUDENT"; }
            default -> { userType = "PARENT"; role = "PARENT"; roleCode = "PARENT"; }
        }
        Long existing = null;
        if (err.isEmpty()) {
            List<Object[]> hit = jdbc.query("select id, institution_id, role from users where lower(email) = ?", (rs, n) -> new Object[] { rs.getLong(1), rs.getObject(2), rs.getString(3) }, email);
            if (!hit.isEmpty()) {
                Object[] h = hit.get(0);
                boolean sameSchool = h[1] != null && ((Number) h[1]).longValue() == inst();
                // one parent can have several children: reuse that parent's existing account instead of making a second one
                if (t.slot().equals("PARENT") && sameSchool && "PARENT".equals(h[2])) existing = (Long) h[0];
                else err.put("email", "This e-mail already belongs to another account.");
            }
        }
        if (!err.isEmpty()) throw new FieldErrorsException(err);

        String temp = null;
        long userId;
        if (existing != null) userId = existing;
        else {
            temp = policy.generate(inst());
            String[] nm = splitName(t.name());
            userId = jdbc.queryForObject("insert into users (institution_id, email, password_hash, full_name, role, active, user_type, status) values (?,?,?,?,?,true,?,'ACTIVE') returning id",
                    Long.class, inst(), email, encoder.encode(temp), t.name().trim(), role, userType);
            jdbc.update("insert into user_profiles (user_id, first_name, last_name, phone, must_change_password, password_changed_at) values (?,?,?,?,true,now())", userId, nm[0], nm[1], digits(t.phone()));
            jdbc.update("insert into user_roles (user_id, role_code, is_primary) values (?,?,true)", userId, roleCode);
        }
        switch (t.slot()) {
            case "STAFF" -> jdbc.update("update teachers set user_id = ?, email = coalesce(nullif(trim(email), ''), ?) where id = ?", userId, email, t.id());
            case "STUDENT" -> jdbc.update("update students set user_id = ? where id = ?", userId, t.id());
            default -> jdbc.update("update students set parent_user_id = ?, guardian_email = coalesce(nullif(trim(guardian_email), ''), ?) where id = ?", userId, email, t.id());
        }
        audit.record("LOGIN_CREATED", t.slot(), t.id(), inst(), "Login " + (existing != null ? "linked" : "created") + " for " + clip(t.name(), 20) + " (" + userType.toLowerCase(Locale.ROOT) + ")");
        return new Issued(slot(target(t.slot(), t.id())), temp, existing != null);
    }

    public Issued reset(String slotRaw, long id) {
        Target t = target(slotRaw, id);
        Acct a = account(t.userId());
        if (a == null) throw ApiException.conflict("This person has no login yet.");
        if (t.slot().equals("PARENT") && count("select count(*) from students where institution_id = ? and parent_user_id = ?", inst(), a.id()) > 1)
            throw ApiException.conflict("This parent account is shared by several children. Reset it from any one of them if you are sure, or ask the parent to use Forgot password.");
        String temp = policy.generate(inst());
        jdbc.update("update users set password_hash = ? where id = ?", encoder.encode(temp), a.id());
        jdbc.update("update user_profiles set must_change_password = true, password_changed_at = now() where user_id = ?", a.id());
        audit.record("LOGIN_PASSWORD_RESET", t.slot(), t.id(), inst(), "Password reset for " + clip(t.name(), 20));
        return new Issued(slot(t), temp, false);
    }

    public Slot setActive(String slotRaw, long id, boolean active) {
        Target t = target(slotRaw, id);
        Acct a = account(t.userId());
        if (a == null) throw ApiException.conflict("This person has no login yet.");
        if (a.id() == current.principal().userId()) throw ApiException.conflict("You can't disable your own account.");
        if (!List.of("TEACHER", "STAFF", "STUDENT", "PARENT").contains(a.role())) throw ApiException.conflict("This account can't be changed here.");
        jdbc.update("update users set active = ?, status = ? where id = ?", active, active ? "ACTIVE" : "INACTIVE", a.id());
        audit.record(active ? "LOGIN_ENABLED" : "LOGIN_DISABLED", t.slot(), t.id(), inst(), "Login " + (active ? "enabled" : "disabled") + " for " + clip(t.name(), 20));
        return slot(t);
    }

    private static String[] splitName(String full) {
        String n = full == null ? "" : full.trim();
        int i = n.lastIndexOf(' ');
        String first = i < 0 ? n : n.substring(0, i).trim();
        String last = i < 0 ? null : n.substring(i + 1).trim();
        return new String[] { first.length() > 100 ? first.substring(0, 100) : first, last };
    }

    private static String digits(String phone) {
        if (phone == null) return null;
        String d = phone.replaceAll("\\D", "");
        return d.length() >= 6 && d.length() <= 15 ? d : null;
    }

    private static String clip(String s, int n) { return s == null ? "" : s.length() > n ? s.substring(0, n) : s; }
}
