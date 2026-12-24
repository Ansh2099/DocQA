package com.docqa.pipeline;

import com.docqa.pipeline.chunk.Chunk;
import java.sql.Types;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class ChunkRepository {

	private final JdbcTemplate jdbc;

	public ChunkRepository(JdbcTemplate jdbc) {
		this.jdbc = jdbc;
	}

	public void replaceChunks(UUID documentId, List<EmbeddedChunk> chunks) {
		jdbc.update("DELETE FROM document_chunks WHERE document_id = ?", documentId);
		jdbc.batchUpdate("""
						INSERT INTO document_chunks (document_id, chunk_index, content, token_count, page_start, page_end, embedding)
						VALUES (?, ?, ?, ?, ?, ?, CAST(? AS vector))
						""",
				chunks,
				chunks.size(),
				(ps, embedded) -> {
					Chunk chunk = embedded.chunk();
					ps.setObject(1, documentId);
					ps.setInt(2, chunk.index());
					ps.setString(3, chunk.content());
					ps.setInt(4, chunk.tokenCount());
					ps.setObject(5, chunk.pageStart(), Types.INTEGER);
					ps.setObject(6, chunk.pageEnd(), Types.INTEGER);
					ps.setString(7, VectorLiteral.of(embedded.embedding()));
				});
	}
}
