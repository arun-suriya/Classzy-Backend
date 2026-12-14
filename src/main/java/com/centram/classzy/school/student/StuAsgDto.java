package com.centram.classzy.school.student;

import java.util.List;

import com.centram.classzy.school.student.StuDto.Child;
import com.centram.classzy.school.student.StuTtDto.Res;
import com.centram.classzy.school.student.StuTtDto.Teacher;

public final class StuAsgDto {
    private StuAsgDto() {}

    /** status: PENDING, OVERDUE, DRAFT, SUBMITTED, GRADED */
    public record Item(String kind, long id, String title, String subject, String type, String assigned, String due, String status, Integer maxMarks, Double marks, String grade, String submittedAt, String feedback, boolean unread) {}
    public record SubjCount(String subject, int count) {}
    public record Overview(Child child, String yearName, String termName, String classLabel, int total, int pending, int submitted, int graded, List<SubjCount> subjects, List<Item> upcoming, List<Item> recent, List<Item> mySubmissions, List<Item> feedback) {}
    public record Page(List<Item> rows, int total, int page, int size, List<String> subjects, List<String> types) {}
    public record FileRef(long id, String name, String type, long size) {}
    public record Sub(String status, String note, String submittedAt, List<FileRef> files) {}
    public record Fb(Double marks, Integer maxMarks, Double percent, String grade, String remarks) {}
    public record Step(String label, String at, boolean done) {}
    public record Detail(Item item, String description, String instructions, String classLabel, String yearName, String termName, Teacher teacher, String assignedAt, String dueTime, Integer daysRemaining,
                         String allowedTypes, int maxFileMb, int maxFiles, Long attachmentId, String attachmentName, List<Res> resources, Sub submission, Fb feedback, boolean canSubmit, String lockReason, List<Step> timeline) {}
}
