package com.centram.classzy.school.teacher;

import java.util.List;

/** Teacher portal: communication and progress reports. */
public final class TchCommDto {
    private TchCommDto() {}

    public record InboxRow(String source, long id, String from, String subject, String when, boolean unread, boolean hasFile) {}
    public record OutRow(String source, long id, String to, String subject, String when) {}
    public record MessageDetail(String source, long id, String from, String to, String subject, String body, String when, Long fileId, String fileName) {}
    public record RecipientOpt(String kind, Long id, String label) {}
    public record ComposeBody(String kind, Long id, String subject, String body, Long fileId) {}

    public record ParentRow(long studentId, String admissionNo, String student, String guardian, String phone, String lastContact, int messages) {}
    public record ThreadMsg(long id, String direction, String author, String subject, String body, String when, Long fileId, String fileName) {}
    public record ParentThread(long studentId, String student, String guardian, String phone, String section, List<ThreadMsg> messages) {}
    public record ThreadBody(String direction, String subject, String body) {}

    public record Notice(long id, String title, String body, String status, String audience, Long sectionId, String sectionLabel, String publishDate, boolean mine, String by) {}
    public record NoticeBody(Long sectionId, String title, String body, String status) {}

    public record SubjectProg(String subject, Double examPct, Double assignmentPct, int done, int total) {}
    public record ExamProg(String exam, String subject, String date, Double marks, Double max, boolean absent) {}
    public record StudentDetail(long studentId, String name, String admissionNo, String section, String guardian, Double attendancePct, Double examPct, String grade, Double assignmentPct,
                                int minAttendance, List<SubjectProg> subjects, List<ExamProg> exams) {}

    public record ColumnOpt(String code, String label) {}
    public record ReportBody(Long sectionId, Long termId, List<String> columns, String title) {}
    public record ReportTable(String title, String subtitle, List<String> heads, List<List<String>> rows) {}
    public record SavedBody(String name, Long sectionId, Long termId, List<String> columns) {}
    public record Saved(long id, String name, String source, Long sectionId, String sectionLabel, Long termId, List<String> columns) {}
}
