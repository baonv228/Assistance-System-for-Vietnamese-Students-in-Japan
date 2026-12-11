package com.sep490.vsa.feature.emergency;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/** JSON shapes of "Khẩn cấp": the public list ({@code /api/emergency-contacts}) and the Admin's management. */
public final class EmergencyDtos {

    private EmergencyDtos() {
    }

    /** One number as everyone sees it. {@code dial} = what the phone dials (digits, #, *, +). */
    public record Contact(Long id, String name, String phone, String dial, String description, String languages,
                          String hours, String regionNote, String sourceUrl, LocalDate verifiedOn) {
    }

    /** One group of the public page, in the fixed order of {@link EmergencyService#CATEGORIES}. */
    public record Group(String category, String label, List<Contact> contacts) {
    }

    /** {@code updatedAt} = the latest change of any number (null when the table is empty). */
    public record PublicList(List<Group> groups, Instant updatedAt) {
    }

    public record Category(String code, String label) {
    }

    /** A row of the Admin page, shown or hidden. */
    public record AdminContact(Long id, String category, String categoryLabel, String name, String phone, String dial,
                               String description, String languages, String hours, String regionNote,
                               String sourceUrl, LocalDate verifiedOn, int sortOrder, boolean active,
                               Instant updatedAt, String updatedByName) {
    }

    /** Field limits sent to the Admin page (the same numbers the server checks). */
    public record Limits(int name, int phone, int dial, int description, int languages, int hours, int regionNote,
                         int sourceUrl) {
    }

    /** {@code today} = the Japan date, the default "Ngày kiểm tra" of a new number. */
    public record AdminList(List<Category> categories, List<AdminContact> contacts, Limits limits, LocalDate today) {
    }

    /**
     * What the Admin sends to add or change a number. {@code dial} may be left empty: it is then taken from
     * {@code phone}. {@code verifiedOn} is "yyyy-MM-dd" (kept as text so a wrong date is a field error).
     * {@code active} is used when adding only (null = shown).
     */
    public record Write(String category, String name, String phone, String dial, String description,
                        String languages, String hours, String regionNote, String sourceUrl, String verifiedOn,
                        Boolean active) {
    }

    public record Saved(boolean changed, AdminContact contact) {
    }

    public record ActiveRequest(Boolean active) {
    }

    /** The whole new order of one group: every id of that group, shown or hidden. */
    public record OrderRequest(String category, List<Long> ids) {
    }

    public record OrderResult(boolean changed, List<AdminContact> contacts) {
    }
}
