package com.centram.classzy.school.student;

import java.util.List;

import com.centram.classzy.school.student.StuDto.Child;
import com.centram.classzy.school.student.StuDto.Period;
import com.centram.classzy.school.student.StuDto.ProgressPoint;
import com.centram.classzy.school.student.StuDto.Work;

public final class StuTtDto {
    private StuTtDto() {}

    public record Slot(long id, String name, String start, String end, String type) {}
    public record Cell(int dow, long slotId, long subjectId, String subject, String teacher, String room) {}
    public record Day(String date, int dow, boolean works, String note) {}
    public record Subj(long id, String name, String code, String type, String teachers, int periodsPerWeek, String nextClass) {}
    /** One entry on the calendar. kind: CLASS, HOMEWORK, ASSIGNMENT, EXAM, EVENT, HOLIDAY, MEETING */
    public record CalItem(String kind, long refId, String title, String date, String endDate, String time, String place, String subject) {}
    public record Teacher(long id, String name, String email) {}
    public record Info(String classLabel, String classTeacher, String room, String yearName, String termName, String schoolName) {}
    public record Week(String start, String end, List<Day> days, List<Slot> slots, List<Cell> cells, boolean published, Info info, List<Subj> subjects, List<CalItem> events) {}
    public record Exam(long examId, long subjectId, String exam, String subject, String type, String date, String start, String end, int maxMarks, boolean past, String status) {}
    public record NextClass(String subject, String date, String start, String end, String room) {}
    public record Overview(Child child, Info info, int subjects, int core, int elective, int classesPerWeek, int maxPerDay, int homeworkPending, int homeworkDueTomorrow, int upcomingExams, String nextExamDate,
                           NextClass next, int classesDone, int classesTotal, List<Period> today, String today_date, List<CalItem> events, List<Subj> subjectRows, List<Exam> examsUpcoming, List<Exam> examsPast) {}
    public record Sched(String day, String period, String start, String end, String room) {}
    public record Res(long id, String title, String type, String topic, String link, Long fileId, String fileName, String teacher, String at) {}
    public record SubjDetail(Subj subj, Info info, Teacher teacher, NextClass next, List<Sched> schedule, int pendingWork, int upcomingExams, Double avgPct, List<Work> work, List<Exam> exams, List<ProgressPoint> progress, List<Res> resources) {}
    public record ExamDetail(Exam exam, Info info, String venue, double hours, Teacher teacher, boolean resultPublished, Double marks, Double percent, String grade, List<Res> resources) {}
}
