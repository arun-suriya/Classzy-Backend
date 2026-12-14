package com.centram.classzy.school.teacher;

import java.util.List;

/** Shapes for the teacher portal's Learning Resources page. */
public final class TchResDto {
    private TchResDto() {}

    /** sharedWith / shareIds are only filled for the teacher's own resources. */
    public record Row(long id, String title, String type, Long fileId, String fileName, String linkUrl, Long sectionId, String classLabel, Long subjectId, String subject, String topic,
                      String visibility, String description, String sharedBy, String date, boolean mine, List<Long> shareIds, List<String> sharedWith) {}

    public record Body(String title, Long sectionId, Long subjectId, String topic, String type, String visibility, String description, Long fileId, String linkUrl, List<Long> shareWith) {}
}
