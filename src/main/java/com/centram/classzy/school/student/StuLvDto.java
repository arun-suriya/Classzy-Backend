package com.centram.classzy.school.student;

import java.util.List;

import com.centram.classzy.school.student.StuDto.Child;

public final class StuLvDto {
    private StuLvDto() {}

    /** One leave type with this year's numbers. remaining = allowed - used - pendingDays. */
    public record Bal(String code, String label, int allowed, int used, int pendingDays, int pendingCount, int remaining, int percentUsed, Integer docAfterDays, String notes) {}
    public record Row(long id, String requestNo, String year, String type, String typeLabel, String from, String to, int days, String reason, String status, String appliedOn, boolean hasDoc) {}
    public record Overview(Child child, String yearName, String classLabel, String guardian, String guardianPhone, int total, int used, int remaining, int pendingCount, List<Row> recent, List<Bal> balance, List<String> guidelines, String teacher) {}
    public record Balance(Child child, String yearName, List<Bal> rows, Bal total, int usedPct, int remainingPct, int pendingPct, List<String> notes) {}
    public record Rules(int advanceDays, int maxDays, int backdateDays, String today) {}
    public record Options(Child child, String yearName, List<Bal> types, Rules rules, List<String> guidelines) {}
    public record YearOpt(long id, String name) {}
    public record Page(List<Row> rows, int total, int page, int size, List<YearOpt> years) {}
    public record Doc(long id, String name, String type, long size) {}
    public record Step(String label, String at, String text, String note, String tone) {}
    public record After(String label, int before, int after, String note) {}
    public record Detail(Row row, Child child, String classLabel, String remarks, String decidedBy, String decidedOn, Doc doc, List<Step> steps, List<After> after, String afterTitle) {}
}
