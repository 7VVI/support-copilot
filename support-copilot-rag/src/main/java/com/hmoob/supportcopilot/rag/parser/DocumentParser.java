package com.hmoob.supportcopilot.rag.parser;

import java.io.InputStream;

public interface DocumentParser {

    String supportedExtension();

    ParsedDocument parse(InputStream inputStream, String sourcePath);
}
