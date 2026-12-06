package com.centram.classzy.school.teacher;

import java.util.List;

/** Records for the teacher portal's tests, question bank and attachments. */
public final class TchStudioDto {
    private TchStudioDto() {}

    public record FileInfo(long id, String name, long size) {}
    public record Attach(long id, Long fileId, String fileName) {}
    public record AttachBody(Long fileId) {}

    public record Question(long id, Long subjectId, String subject, String topic, String qtype, String text, int marks) {}
    public record QuestionBody(Long subjectId, String topic, String qtype, String text, Integer marks) {}

    public record TermOpt(long id, String name) {}
    public record TestRow(long examId, long sectionId, long subjectId, String sectionLabel, String subject, String name, Long termId, String term, String date, String startTime, String endTime,
                          double maxMarks, String examStatus, String phase, boolean mine, boolean canEdit, String instructions, Long fileId, String fileName, String resultStatus, int entered, int total) {}
    public record TestBody(Long sectionId, Long subjectId, Long termId, String name, String date, String startTime, String endTime, Double maxMarks, String instructions, Long fileId, String status) {}

    public static final List<String> QTYPES = List.of("COMPREHENSION", "MCQ", "SHORT", "LONG", "TRUE_FALSE");
}
