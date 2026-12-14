package com.centram.classzy.school.teacher;

public final class TchSetDto {
    private TchSetDto() {}

    public record Extras(boolean meetEmail, boolean meetApp, String theme, Long photoFileId) {}
    public record ExtrasBody(Boolean meetEmail, Boolean meetApp, String theme) {}
    public record PhotoBody(Long fileId) {}
    public record PasswordBody(String current, String next, String confirm) {}
}
