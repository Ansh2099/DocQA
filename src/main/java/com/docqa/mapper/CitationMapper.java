package com.docqa.mapper;

import com.docqa.ask.ChunkMatch;
import com.docqa.dto.CitationResponse;
import org.springframework.stereotype.Component;

@Component
public class CitationMapper {

	private static final int EXCERPT_LENGTH = 300;

	public CitationResponse toResponse(int source, ChunkMatch match) {
		if (match == null) {
			return null;
		}
		return new CitationResponse(
				source,
				match.documentId(),
				match.filename(),
				match.chunkIndex(),
				match.pageStart(),
				match.pageEnd(),
				Math.round(match.similarity() * 1000) / 1000.0,
				excerpt(match.content()));
	}

	private static String excerpt(String content) {
		return content.length() <= EXCERPT_LENGTH ? content : content.substring(0, EXCERPT_LENGTH) + "…";
	}
}
