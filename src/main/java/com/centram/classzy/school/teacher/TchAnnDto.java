package com.centram.classzy.school.teacher;

import java.util.List;

public final class TchAnnDto {
    private TchAnnDto() {}

    public record Opt(String code, String label) {}
    public record Options(List<Opt> categories, List<Opt> targets, List<TchDto.SecOpt> sections, int unread) {}
    /** status is DRAFT, SCHEDULED (publish date still ahead) or PUBLISHED. */
    public record Row(long id, String title, String category, String target, String audienceLabel, Long sectionId, String publishDate, String status, String by, boolean mine, boolean unread,
                      Long fileId, String fileName, String updatedOn) {}
    public record Detail(Row row, String body) {}
    /** action: DRAFT, SCHEDULE or PUBLISH. publishDate (yyyy-MM-dd) only matters for SCHEDULE. */
    public record Body(String title, String category, String target, Long sectionId, String body, Long fileId, String publishDate, String action) {}
    public record Alerts(int announcements, int meetings, int total) {}
}
