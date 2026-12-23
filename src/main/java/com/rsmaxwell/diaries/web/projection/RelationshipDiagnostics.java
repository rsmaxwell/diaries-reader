package com.rsmaxwell.diaries.web.projection;

/** 0093-CHG: one fragment kind, so the type-specific counts were removed. */
public record RelationshipDiagnostics(
        int pagesWithoutDiary,
        int marqueesWithoutPage,
        int marqueesWithoutFragment,
        int fragmentsWithoutPageId,
        int fragmentsWithMissingPage,
        int fragmentPagesWithoutDiary,
        int fragmentsWithoutPage,
        int imagesReferencedButMissing,
        int imagesReferencedButInvalid,
        int inconsistentFragmentMarqueeLinks,
        int inconsistentFragmentMarqueePages) {
}
