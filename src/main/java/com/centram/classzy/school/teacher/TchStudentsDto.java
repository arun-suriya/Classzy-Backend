package com.centram.classzy.school.teacher;

import java.util.List;

/** Shapes for the teacher portal's Students page. */
public final class TchStudentsDto {
    private TchStudentsDto() {}

    public record Code(String code, String label) {}

    public record Row(long studentId, String rollNo, String name, String status, Double attendancePct, Double avgMarks, String grade, boolean lowAttendance, boolean needsSupport, boolean isNew) {}
    public record Overview(String sectionLabel, int total, int newCount, int onLeave, int alerts, int needSupport, int minAttendance, List<Row> rows, List<Code> categories) {}

    public record Day(String date, String status, String remarks) {}
    public record AttHistory(long studentId, String name, String section, String from, String to, int present, int absent, int late, int onLeave, Double pct, int minAttendance, List<Day> days) {}

    public record NoteRow(long id, long studentId, String student, String admissionNo, String category, String categoryLabel, String date, String note, String followUpDate, String followUpStatus,
                          boolean overdue, String by, boolean mine) {}
    public record NoteBody(Long studentId, String category, String date, String note, String followUpDate) {}

    public record Guardian(long studentId, String admissionNo, String student, String guardianName, String relationship, String phone) {}
}
