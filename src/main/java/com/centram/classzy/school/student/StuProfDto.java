package com.centram.classzy.school.student;

import java.util.List;
import java.util.Map;

import com.centram.classzy.school.student.StuDto.Child;

public final class StuProfDto {
    private StuProfDto() {}

    public record Guardian(long id, String name, String relation, boolean primary, String mobile, String email, String occupation, String organization, String workPhone, String address, boolean pickup, boolean acadNotif, boolean feeNotif) {}
    public record GuardianBody(String name, String relation, Boolean primary, String mobile, String email, String occupation, String organization, String workPhone, String address, Boolean pickup, Boolean acadNotif, Boolean feeNotif) {}
    public record Emergency(long id, String name, String relation, int priority, String mobile, String altMobile, String email, String address, boolean pickup, boolean medical, String availability) {}
    public record EmergencyBody(String name, String relation, Integer priority, String mobile, String altMobile, String email, String address, Boolean pickup, Boolean medical, String availability) {}
    public record Doc(long id, String name, String category, String uploadedOn, String expiry, String status, String fileName, long size, boolean canDelete) {}
    public record ReviewBody(String status) {}
    /** What the school holds and the student/parent cannot change here. */
    public record School(String fullName, String firstName, String lastName, String admissionNo, String dob, String gender, String classLabel, String rollNo, String classTeacher, String admissionDate, Double attendancePct, int minAttendance, String yearName, String schoolName) {}
    public record View(Child child, School school, Map<String, String> personal, Map<String, String> medical, List<Guardian> guardians, List<Emergency> emergency, List<Doc> documents, List<String> categories, boolean hasPhoto, int completion, String updatedAt, String updatedBy) {}
}
