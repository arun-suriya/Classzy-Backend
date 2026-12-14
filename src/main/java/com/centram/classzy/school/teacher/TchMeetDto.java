package com.centram.classzy.school.teacher;

import java.util.List;

/** Shapes for the teacher portal's Parent Meetings page. */
public final class TchMeetDto {
    private TchMeetDto() {}

    public record Row(long id, String date, String start, String end, int duration, long studentId, String student, String admissionNo, String classLabel, String guardian, String relation, String phone,
                      String topic, String mode, String place, String agenda, String source, String status, String outcome, String outcomeNotes, String followUpDate, String followUpStatus,
                      String requestedDate, String requestedTime, String statusNote, boolean ended) {}
    public record Summary(int upcoming, int requests, int completed, int followUps) {}
    public record Page(Summary summary, List<Row> rows) {}

    public record Body(Long studentId, String topic, String date, String startTime, Integer duration, String mode, String place, String agenda) {}
    public record Slot(String date, String startTime, Integer duration, String mode, String place) {}
    public record Reason(String reason) {}
    public record Outcome(String outcome, String notes, String followUpDate) {}
}
