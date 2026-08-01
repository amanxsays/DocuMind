package com.accenture.intern.docmind.aiservices.embedding.parser;

import org.jsoup.nodes.Element;

public interface BlockParser {
    boolean supports(Element element);
    void parse(Element element, ParseContext context);
}
