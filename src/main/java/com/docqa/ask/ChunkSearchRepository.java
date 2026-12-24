package com.docqa.ask;

import com.docqa.pipeline.VectorLiteral;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class ChunkSearchRepository {

	private static final String SEARCH = """
			SELECT * FROM (
			    SELECT c.document_id, d.filename, c.chunk_index, c.page_start, c.page_end, c.content,
			           c.embedding <=> CAST(:query AS vector) AS distance
			    FROM   document_chunks c
			    JOIN   documents d ON d.id = c.document_id
			    WHERE  d.status = 'READY' %s
			    ORDER  BY c.embedding <=> CAST(:query AS vector)
			    LIMIT  :topK
			) nearest
			WHERE  nearest.distance <= :maxDistance
			ORDER  BY nearest.distance
			""";

	private final JdbcClient jdbc;

	public ChunkSearchRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@Transactional(readOnly = true)
	public List<ChunkMatch> search(float[] query, List<UUID> documentIds, int topK, double maxDistance) {
		jdbc.sql("SET LOCAL hnsw.iterative_scan = relaxed_order").update();
		String filter = documentIds == null ? "" : "AND c.document_id IN (:documentIds)";
		JdbcClient.StatementSpec statement = jdbc.sql(SEARCH.formatted(filter))
				.param("query", VectorLiteral.of(query))
				.param("topK", topK)
				.param("maxDistance", maxDistance);
		if (documentIds != null) {
			statement = statement.param("documentIds", documentIds);
		}
		return statement
				.query((rs, rowNum) -> new ChunkMatch(
						rs.getObject("document_id", UUID.class),
						rs.getString("filename"),
						rs.getInt("chunk_index"),
						rs.getObject("page_start", Integer.class),
						rs.getObject("page_end", Integer.class),
						rs.getString("content"),
						1 - rs.getDouble("distance")))
				.list();
	}
}
