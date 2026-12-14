package com.centram.classzy.school.student;

import java.util.List;

import com.centram.classzy.school.student.StuDto.Child;

public final class StuAttDto {
    private StuAttDto() {}

    public record Counts(int present, int absent, int late, int halfDay, int onLeave, int marked, Double pct) {}
    public record Row(String date, String day, String status, String in, String out, String duration, String remarks) {}
    public record TermOpt(long id, String name, String start, String end) {}
    public record Overview(Child child, String yearName, Long termId, String from, String to, List<TermOpt> terms, Counts total, int minPct, boolean below, String month, Counts monthCounts, List<Row> recent) {}
    public record Page(List<Row> rows, int total, int page, int size) {}
    public record PeriodRow(int no, String name, String start, String end, String subject, String teacher, String room, String status) {}
    public record Day(String date, String dayName, boolean working, String note, String status, String remarks, String in, String out, String duration, String markedBy, String markedOn,
                      String yearName, String termName, String classLabel, List<PeriodRow> periods) {}
    public record SubjAtt(String subject, int held, int attended, int absent, Double pct) {}
    public record Note(String date, String status, String text) {}
    public record Month(String month, String studentName, String classLabel, String admissionNo, Counts counts, int workingDays, List<Row> rows, List<String> offDays, List<SubjAtt> subjects, List<Note> notes) {}
    public record MonthLine(String month, String label, int workingDays, int present, int absent, int late, int halfDay, int onLeave, Double pct) {}
    public record Report(String yearName, Long termId, List<TermOpt> terms, List<MonthLine> months, Counts total) {}
}
