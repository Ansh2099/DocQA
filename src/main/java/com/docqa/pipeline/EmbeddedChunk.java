package com.docqa.pipeline;

import com.docqa.pipeline.chunk.Chunk;

public record EmbeddedChunk(Chunk chunk, float[] embedding) {
}
