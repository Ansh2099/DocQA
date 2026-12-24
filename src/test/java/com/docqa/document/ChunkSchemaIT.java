package com.docqa.document;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.docqa.IntegrationTest;
import java.util.Arrays;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;

class ChunkSchemaIT extends IntegrationTest {

	private UUID documentId;

	@BeforeEach
	void createDocument() {
		documentId = UUID.fromString(upload("handbook.txt", bytes("Vacation policy.")).field("id"));
	}

	@Test
	void storesA768DimensionChunk() {
		insertChunk(0, vector(768, 0.1f), 1, 1);

		assertThat(jdbc.sql("SELECT vector_dims(embedding) FROM document_chunks").query(Integer.class).single())
				.isEqualTo(768);
	}

	@Test
	void rejectsAVectorOfTheWrongSize() {
		assertThatThrownBy(() -> insertChunk(0, vector(767, 0.1f), null, null))
				.isInstanceOf(DataAccessException.class)
				.hasMessageContaining("expected 768 dimensions");
	}

	@Test
	void rejectsTheSameChunkIndexTwice() {
		insertChunk(0, vector(768, 0.1f), null, null);

		assertThatThrownBy(() -> insertChunk(0, vector(768, 0.2f), null, null))
				.isInstanceOf(DataIntegrityViolationException.class)
				.hasMessageContaining("document_chunks_index_unique");
	}

	@Test
	void rejectsAPageRangeThatEndsBeforeItStarts() {
		assertThatThrownBy(() -> insertChunk(0, vector(768, 0.1f), 3, 2))
				.isInstanceOf(DataIntegrityViolationException.class)
				.hasMessageContaining("document_chunks_pages_check");
	}

	@Test
	void deletingTheDocumentDeletesItsChunks() {
		insertChunk(0, vector(768, 0.1f), null, null);

		jdbc.sql("DELETE FROM documents WHERE id = :id").param("id", documentId).update();

		assertThat(jdbc.sql("SELECT count(*) FROM document_chunks").query(Long.class).single()).isZero();
	}

	@Test
	void cosineDistanceRanksTheCloserVectorFirst() {
		float[] query = vector(768, 0f);
		query[0] = 1f;
		float[] close = vector(768, 0f);
		close[0] = 0.9f;
		close[1] = 0.1f;
		float[] far = vector(768, 0f);
		far[1] = 1f;
		insertChunk(0, far, null, null);
		insertChunk(1, close, null, null);

		Integer nearest = jdbc.sql("""
						SELECT chunk_index FROM document_chunks
						ORDER BY embedding <=> CAST(:query AS vector)
						LIMIT 1
						""")
				.param("query", literal(query))
				.query(Integer.class)
				.single();

		assertThat(nearest).isEqualTo(1);
	}

	@Test
	void hnswCosineIndexExists() {
		String definition = jdbc.sql("SELECT indexdef FROM pg_indexes WHERE indexname = 'idx_document_chunks_embedding'")
				.query(String.class)
				.single();

		assertThat(definition).contains("USING hnsw").contains("vector_cosine_ops");
	}

	private void insertChunk(int index, float[] embedding, Integer pageStart, Integer pageEnd) {
		jdbc.sql("""
						INSERT INTO document_chunks (document_id, chunk_index, content, token_count, page_start, page_end, embedding)
						VALUES (:documentId, :index, 'text', 1, :pageStart, :pageEnd, CAST(:embedding AS vector))
						""")
				.param("documentId", documentId)
				.param("index", index)
				.param("pageStart", pageStart)
				.param("pageEnd", pageEnd)
				.param("embedding", literal(embedding))
				.update();
	}

	private static float[] vector(int dimensions, float value) {
		float[] vector = new float[dimensions];
		Arrays.fill(vector, value);
		return vector;
	}

	private static String literal(float[] vector) {
		StringBuilder text = new StringBuilder("[");
		for (int i = 0; i < vector.length; i++) {
			if (i > 0) {
				text.append(',');
			}
			text.append(vector[i]);
		}
		return text.append(']').toString();
	}
}
