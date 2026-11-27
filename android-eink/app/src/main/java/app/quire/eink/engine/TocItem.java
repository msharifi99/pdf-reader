package app.quire.eink.engine;

/**
 * One contents entry (jump with Reader.goToToc). page is the 0-based page index in the current layout, or -1
 * while the page counts for earlier chapters are still being computed (Reader.onMeta fires with a fresh list).
 */
public final class TocItem {
    public final String title;
    public final int level, chapter, chapterPage, page;
    public TocItem(String title, int level, int chapter, int chapterPage, int page) {
        this.title = title; this.level = level; this.chapter = chapter; this.chapterPage = chapterPage; this.page = page;
    }
}
