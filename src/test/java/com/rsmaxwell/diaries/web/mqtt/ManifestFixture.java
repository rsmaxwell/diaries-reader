package com.rsmaxwell.diaries.web.mqtt;

final class ManifestFixture {
    static String counts(int diaries, int pages, int fragments, int marquees, int images) {
        return """
                {"schemaVersion":1,"counts":{"diaries":%d,"pages":%d,"fragments":%d,"marquees":%d,"images":%d}}
                """.formatted(diaries, pages, fragments, marquees, images);
    }
}
