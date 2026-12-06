package com.centram.classzy.school.access;

import java.util.List;

public final class AccDto {
    private AccDto() {}

    /** One sign-in account a person can have: STAFF (their own), STUDENT (their own) or PARENT (the guardian's). */
    public record Slot(String slot, String label, String person, String state, Long userId, String email, String suggestedEmail, boolean canSignIn,
                       String note, List<String> roleOptions, int sharedChildren) {}
    public record LoginRow(long id, String primary, String parent) {}
    public record CreateBody(String email, String roleCode) {}
    public record StatusBody(Boolean active) {}
    public record Issued(Slot slot, String temporaryPassword, boolean reused) {}
}
