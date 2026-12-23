package com.rsmaxwell.diaries.web.model;

import java.math.BigDecimal;
import java.time.DateTimeException;
import java.time.LocalDate;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * 0093-CHG: one fragment kind. A fragment may have text, a Marquee (DATED only), a
 * catalogue Image and an image link. A {@code type} field in an older retained payload
 * is ignored.
 */
@JsonIgnoreProperties({"type"})
public record FragmentItem(
        long id,
        long version,
        int year,
        Integer month,
        Integer day,
        BigDecimal sequence,
        String text,
        Long pageId,
        Long imageId,
        Long marqueeId,
        String imageLinkUrl,
        Long diaryId,
        FragmentPlacement placement) {

    public FragmentItem {
        Validation.positiveId(id, "fragment id");
        Validation.nonNegative(version, "fragment version");
        sequence = Validation.notNull(sequence, "fragment sequence");
        text = Validation.notNull(text, "fragment text");
        placement = placement == null ? FragmentPlacement.DATED : placement;
        if (diaryId != null) Validation.positiveId(diaryId, "fragment diaryId");
        if (placement != FragmentPlacement.DATED && (pageId != null || diaryId != null || marqueeId != null
                || month != null || day != null)) {
            throw new IllegalArgumentException("annual fragment requires year-only ownership and no Page/Diary/Marquee/date");
        }
        if (pageId != null) {
            Validation.positiveId(pageId, "fragment pageId");
        }
        if (imageId != null) {
            Validation.positiveId(imageId, "fragment imageId");
        }
        if (marqueeId != null) {
            Validation.positiveId(marqueeId, "fragment marqueeId");
        }
        if (year < 1 || year > 9999) throw new IllegalArgumentException("invalid year");
        if (placement == FragmentPlacement.DATED) {
            try {
                LocalDate.of(year, month, day);
            } catch (DateTimeException | NullPointerException exception) {
                throw new IllegalArgumentException("invalid fragment date", exception);
            }
        }
    }

    /** Constructor for DATED fragments with an optional image link. */
    public FragmentItem(long id, long version, int year, int month, int day,
            BigDecimal sequence, String text, Long pageId,
            Long imageId, Long marqueeId, String imageLinkUrl) {
        this(id, version, year, month, day, sequence, text, pageId,
                imageId, marqueeId, imageLinkUrl, null, FragmentPlacement.DATED);
    }

    /** Constructor for DATED fragments without an image link. */
    public FragmentItem(long id, long version, int year, int month, int day,
            BigDecimal sequence, String text, Long pageId, Long imageId, Long marqueeId) {
        this(id, version, year, month, day, sequence, text, pageId, imageId, marqueeId, null);
    }

    @JsonCreator(mode = JsonCreator.Mode.PROPERTIES)
    public static FragmentItem fromJson(
            @JsonProperty("id") long id,
            @JsonProperty("version") long version,
            @JsonProperty("year") int year,
            @JsonProperty("month") Integer month,
            @JsonProperty("day") Integer day,
            @JsonProperty("sequence") BigDecimal sequence,
            @JsonProperty("text") String text,
            @JsonProperty("pageId") Long pageId,
            @JsonProperty("imageId") Long imageId,
            @JsonProperty("marqueeId") Long marqueeId,
            @JsonProperty("imageLinkUrl") String imageLinkUrl,
            @JsonProperty("diaryId") Long diaryId,
            @JsonProperty("placement") FragmentPlacement placement) {
        return new FragmentItem(
                id, version, year, month, day, sequence, text, pageId,
                imageId, marqueeId, imageLinkUrl, diaryId, placement);
    }

    public LocalDate date() {
        return LocalDate.of(year, month, day);
    }

    /** True when the fragment references a catalogue Image. */
    public boolean hasImage() {
        return imageId != null;
    }
}
