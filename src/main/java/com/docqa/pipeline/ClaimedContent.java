package com.docqa.pipeline;

import com.docqa.document.FileType;

public record ClaimedContent(FileType fileType, byte[] content) {
}
