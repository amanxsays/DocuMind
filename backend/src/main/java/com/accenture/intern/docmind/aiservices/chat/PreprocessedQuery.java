package com.accenture.intern.docmind.aiservices.chat;

public class PreprocessedQuery {
    private String originalQuery;
    private String retrievalQuery;
    private String detectedLanguage;
    private boolean translated;

    public PreprocessedQuery(String originalQuery, String retrievalQuery, String detectedLanguage, boolean translated) {
        this.originalQuery = originalQuery;
        this.retrievalQuery = retrievalQuery;
        this.detectedLanguage = detectedLanguage;
        this.translated = translated;
    }

    public String getOriginalQuery() {
        return originalQuery;
    }

    public String getRetrievalQuery() {
        return retrievalQuery;
    }

    public String getDetectedLanguage() {
        return detectedLanguage;
    }

    public boolean isTranslated() {
        return translated;
    }

    @Override
    public String toString() {
        return "PreprocessedQuery{" +
                "originalQuery='" + originalQuery + '\'' +
                ", retrievalQuery='" + retrievalQuery + '\'' +
                ", detectedLanguage='" + detectedLanguage + '\'' +
                ", translated=" + translated +
                '}';
    }
}
