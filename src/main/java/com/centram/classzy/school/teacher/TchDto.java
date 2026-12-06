package com.centram.classzy.school.teacher;

import java.util.List;

public final class TchDto {
    private TchDto() {}

    // ---- shared
    public record Opt(long id, String label) {}
    public record SecOpt(long sectionId, long classId, String label, boolean classTeacher) {}
    public record PairOpt(long sectionId, long subjectId, String sectionLabel, String subject) {}
    public record Options(String today, boolean linked, List<SecOpt> sections, List<PairOpt> pairs, int minAttendance, String schoolName, String designation, String yearName) {}

    // ---- profile
    public record Qual(long id, String title, String institute, Integer year, String status) {}
    public record AssignRow(String subject, String classLabel, String role) {}
    public record Notif(boolean assignEmail, boolean assignApp, boolean parentEmail, boolean parentApp, boolean announceEmail, boolean announceApp) {}
    public record Prefs(String language, String timeZone, String dateFormat, Long defaultSectionId) {}
    public record Profile(boolean linked, Long id, String name, String staffCode, String email, String phone, String designation, String department,
                          String joiningDate, String about, List<String> subjects, List<String> classTeacherOf, int sectionsTaught, List<Qual> quals,
                          String firstName, String lastName, String yearName, List<String> classes, List<AssignRow> assignments, Notif notif, Prefs prefs, List<SecOpt> sectionOptions) {}
    public record ProfileBody(String firstName, String lastName, String phone, String about) {}
    public record NotifBody(Boolean assignEmail, Boolean assignApp, Boolean parentEmail, Boolean parentApp, Boolean announceEmail, Boolean announceApp) {}
    public record PrefsBody(String language, String timeZone, String dateFormat, Long defaultSectionId) {}
    public record QualBody(String title, String institute, Integer year) {}

    // ---- home
    public record PeriodRow(String slot, String start, String end, String type, String sectionLabel, Long sectionId, String subject, String room, String status) {}
    public record Todo(String kind, String title, String detail, String tag, String link) {}
    public record ClassChip(String label, int students) {}
    public record EventRow(long id, String title, String date, String endDate, String time, String location, String category) {}
    public record NoticeRow(long id, String title, String body, String publishDate, String audience) {}
    public record Home(boolean linked, String today, String name, String designation, String schoolName, String yearName, int sections, int students, int periodsToday, int periodsDone,
                       int attendanceMarked, int attendanceTotal, int attendancePending, int toGrade, int marksPending, int messagesSent, List<ClassChip> classes,
                       List<PeriodRow> schedule, List<Todo> todo, List<EventRow> events, List<NoticeRow> notices) {}

    // ---- classes
    public record MyClass(long sectionId, long classId, String grade, String section, String label, String room, int students, boolean classTeacher,
                          List<String> subjects, Double attendancePct, int atRisk, String classTeacherName, String yearName) {}
    public record RosterRow(long studentId, String admissionNo, String name, String guardian, String guardianPhone, Double attendancePct, boolean atRisk) {}
    public record Roster(MyClass info, List<RosterRow> students) {}

    // ---- timetable
    public record SlotRow(long id, String name, String start, String end, String type) {}
    public record Cell(int dow, long slotId, long sectionId, String sectionLabel, String subject, String room) {}
    public record Week(List<SlotRow> slots, List<Cell> cells, int unpublishedSections, int periodsPerWeek) {}

    public record MonthDay(String date, int lessons, String holiday, List<EventRow> events) {}
    public record Month(String month, List<MonthDay> days) {}

    public record AttException(long studentId, String admissionNo, String name, String status, String remarks) {}
    public record AttDaySummary(String date, String sectionLabel, boolean schoolDay, String offReason, boolean canEdit, int total, int marked, int present, int absent, int late, int onLeave, List<AttException> exceptions) {}
    public record AttReportRow(long studentId, String admissionNo, String name, int present, int absent, int late, int onLeave, int marked, Double pct) {}
    public record AttReport(String sectionLabel, String from, String to, int minPercent, int students, int days, Double classPct, List<AttReportRow> rows) {}

    // ---- attendance
    public record AttSummary(long sectionId, String label, int total, int marked, int present, int absent, int late, int onLeave) {}
    public record LeaveRow(long id, String student, String admissionNo, String section, String type, String from, String to, String reason, String status) {}
    public record AttToday(String date, List<AttSummary> sections, List<LeaveRow> leaves) {}

    // ---- exams
    public record ExamTask(long examId, String exam, String examType, String startDate, String endDate, long sectionId, String sectionLabel, long subjectId, String subject,
                           String paperDate, String paperTime, Double maxMarks, String resultStatus, int entered, int total) {}

    // ---- progress
    public record StudentProgress(long studentId, String admissionNo, String name, Double attendancePct, Double examPct, Double assignmentPct, int assignmentsDone, int assignmentsTotal, boolean atRisk, String grade) {}
    public record Progress(String sectionLabel, Long subjectId, String subject, int students, Double avgAttendance, Double avgExam, Double avgAssignment, int atRisk,
                           int minAttendance, List<StudentProgress> rows) {}

    // ---- communication
    public record SentRow(long id, String subject, String audience, String channel, String status, String when, int recipients) {}
    public record SendBody(Long sectionId, String channel, String subject, String body) {}
}
