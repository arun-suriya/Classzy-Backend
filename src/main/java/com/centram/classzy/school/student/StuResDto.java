package com.centram.classzy.school.student;

import java.util.List;

import com.centram.classzy.school.student.StuDto.Child;

public final class StuResDto {
    private StuResDto() {}

    public record TermOpt(long id, String name, String start, String end, boolean hasData) {}
    public record SubjRes(long subjectId, String subject, double max, double obtained, Double pct, String grade, String result, Double classAvg, Double gradeAvg, String remark) {}
    public record Totals(double max, double obtained, Double pct, String grade) {}
    public record GradeCount(String grade, int count) {}
    public record Trend(long termId, String label, Double pct) {}
    public record Bar(String name, Double pct) {}
    public record Overview(Child child, String yearName, Long termId, String termName, List<TermOpt> terms, boolean published, Double pct, Double delta, String grade, String gradeNote, int subjects, int passed, int distinctions,
                           Integer rank, int classSize, Integer rankDelta, List<Trend> trend, List<GradeCount> dist, List<Bar> top, List<Bar> improve) {}
    public record Results(Long termId, String termName, List<TermOpt> terms, boolean published, List<SubjRes> rows, Totals totals) {}
    public record Attend(int presentDays, int totalDays, Double pct) {}
    public record Card(Child child, String classLabel, String admissionNo, String classTeacher, String yearName, Long termId, String termName, List<TermOpt> terms, boolean published, List<SubjRes> rows, Totals totals,
                       Double delta, Integer rank, int classSize, Integer rankDelta, Attend attendance, List<GradeCount> dist, List<String> strengths, List<String> improvements, String summary, String generatedOn, boolean passed) {}
    public record CompareRow(String subject, Double me, Double section, Double grade) {}
    public record Progress(Long termId, List<TermOpt> terms, List<Trend> overall, List<Bar> subjects, String subject, Long subjectId, List<Trend> subjectTrend, List<Bar> assessments, List<CompareRow> compare, boolean published) {}
}
