package com.centram.classzy.school.student;

import java.util.List;

public final class StuDto {
    private StuDto() {}

    public record Child(long id, String name, String admissionNo, Long sectionId, Long classId, String className, String sectionName, boolean self) {}
    /** viewer is STUDENT (the student signed in) or PARENT (a guardian, who may have several children). */
    public record Me(boolean linked, String viewer, String viewerName, List<Child> children, String schoolName, String yearName) {}
    public record Period(String name, String start, String end, String type, String subject, String teacher, String room, String status) {}
    public record Task(String kind, long id, String title, String subtitle, String date, String time, String status) {}
    public record Item(String title, String date, String endDate, String time, String place, String category) {}
    public record AnnRow(long id, String title, String excerpt, String date, String by, String category, Long fileId, String fileName, boolean unread, boolean mine) {}
    public record AnnDetail(AnnRow row, String body) {}
    public record Home(Child child, String schoolName, String yearName, String date, boolean schoolDay, int classesTotal, int classesDone, int assignmentsPending, int testsNextWeek,
                       String leaveNote, Double attendancePct, int minAttendance, List<Period> today, List<Task> tasks, List<Item> todayItems, List<AnnRow> announcements) {}
    public record Field(String label, String value) {}
    public record Profile(Child child, String classLabel, String yearName, String schoolName, List<Field> overview, List<Field> personal, List<Field> guardian, List<Field> medical, List<Field> emergency) {}
    public record SubjectRow(long id, String name, String teachers, int periodsPerWeek, Double examPct, String grade) {}
    public record Academics(String classLabel, String classTeacher, String room, int classmates, List<SubjectRow> subjects) {}
    public record Slot(long id, String name, String start, String end, String type) {}
    public record Cell(int dow, long slotId, String subject, String teacher, String room) {}
    public record Week(List<Slot> slots, List<Cell> cells, boolean published) {}
    public record DayView(String date, boolean schoolDay, String note, List<Period> periods) {}
    public record ExamRow(long examId, String exam, String subject, String date, String start, String end, int maxMarks, boolean past) {}
    public record AttDay(String date, String status, String remarks) {}
    public record Leave(long id, String type, String typeLabel, String from, String to, String reason, String status, String decidedBy) {}
    public record Attendance(String month, int present, int absent, int late, int onLeave, int markedDays, Double pct, int minPct, boolean below, List<AttDay> days,
                             int monthPresent, int monthAbsent, List<Leave> leaves) {}
    public record Work(String kind, long id, String title, String description, String subject, String dueDate, Integer maxMarks, Double marks, String status, Long fileId, String fileName) {}
    public record WorkList(int pending, int submitted, List<Work> items) {}
    public record Opt(String code, String label) {}
    public record ExamPart(String exam, String date, double obtained, double max) {}
    public record ResultRow(String subject, double obtained, double max, Double percent, String grade, List<ExamPart> exams) {}
    public record Results(Long termId, String termName, List<Opt> terms, List<ResultRow> subjects, Double overallPct, String overallGrade, double totalObtained, double totalMax, boolean published) {}
    public record ProgressPoint(String exam, String date, Double percent) {}
    public record LeaveOptions(List<Opt> types, List<Leave> mine) {}
    public record LeaveBody(String type, String from, String to, String reason) {}
    public record MsgRow(long id, String direction, String who, String subject, String excerpt, String at, boolean unread, Long teacherId) {}
    public record MsgDetail(MsgRow row, String body) {}
    public record MsgBody(Long teacherId, String subject, String body) {}
    public record Teacher(long id, String name, String subjects, boolean classTeacher) {}
    public record Alerts(int announcements, int messages, int total) {}
}
