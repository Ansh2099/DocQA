package com.docqa.pipeline.chunk;

public record Chunk(int index, String content, int tokenCount, Integer pageStart, Integer pageEnd) {
}
