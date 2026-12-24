package com.docqa.mapper;

import static org.assertj.core.api.Assertions.assertThat;

import com.docqa.ask.ChunkMatch;
import com.docqa.dto.CitationResponse;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CitationMapperTest {

	private final CitationMapper mapper = new CitationMapper();

	@Test
	void mapsEveryField() {
		UUID documentId = UUID.randomUUID();

		CitationResponse citation = mapper.toResponse(2, new ChunkMatch(documentId, "handbook.pdf", 7, 4, 5, "Vacation is 20 days.", 0.81234));

		assertThat(citation).isEqualTo(new CitationResponse(2, documentId, "handbook.pdf", 7, 4, 5, 0.812, "Vacation is 20 days."));
	}

	@Test
	void longContentIsCutTo300Characters() {
		CitationResponse citation = mapper.toResponse(1, new ChunkMatch(UUID.randomUUID(), "a.txt", 0, null, null, "x".repeat(500), 0.7));

		assertThat(citation.excerpt()).isEqualTo("x".repeat(300) + "…");
	}

	@Test
	void nullMatchGivesNull() {
		assertThat(mapper.toResponse(1, null)).isNull();
	}
}
