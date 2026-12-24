package com.docqa.document;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class DocumentRepository {

	private static final String SELECT_DOCUMENT = """
			SELECT id, filename, file_type, size_bytes, status, attempt_count, last_error,
			       next_retry_at, created_at, updated_at,
			       (SELECT count(*) FROM document_chunks c WHERE c.document_id = documents.id) AS chunk_count
			FROM documents
			""";

	private final JdbcClient jdbc;

	public DocumentRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	public Optional<UUID> insertIfAbsent(NewDocument document) {
		return jdbc.sql("""
						INSERT INTO documents (filename, file_type, size_bytes, content_hash, content)
						VALUES (:filename, :fileType, :sizeBytes, :contentHash, :content)
						ON CONFLICT (content_hash) DO NOTHING
						RETURNING id
						""")
				.param("filename", document.filename())
				.param("fileType", document.fileType().name())
				.param("sizeBytes", document.sizeBytes())
				.param("contentHash", document.contentHash())
				.param("content", document.content())
				.query(UUID.class)
				.optional();
	}

	public Optional<DocumentRow> findByHash(String contentHash) {
		return jdbc.sql(SELECT_DOCUMENT + "WHERE content_hash = :contentHash")
				.param("contentHash", contentHash)
				.query(DocumentRepository::mapRow)
				.optional();
	}

	public Optional<DocumentRow> findById(UUID id) {
		return jdbc.sql(SELECT_DOCUMENT + "WHERE id = :id")
				.param("id", id)
				.query(DocumentRepository::mapRow)
				.optional();
	}

	public Map<UUID, DocumentStatus> findStatuses(Collection<UUID> ids) {
		Map<UUID, DocumentStatus> statuses = new HashMap<>();
		jdbc.sql("SELECT id, status FROM documents WHERE id IN (:ids)")
				.param("ids", ids)
				.query(rs -> {
					statuses.put(rs.getObject("id", UUID.class), DocumentStatus.valueOf(rs.getString("status")));
				});
		return statuses;
	}

	public boolean anyReady() {
		return jdbc.sql("SELECT EXISTS (SELECT 1 FROM documents WHERE status = 'READY')")
				.query(Boolean.class)
				.single();
	}

	private static DocumentRow mapRow(ResultSet rs, int rowNum) throws SQLException {
		return new DocumentRow(
				rs.getObject("id", UUID.class),
				rs.getString("filename"),
				FileType.valueOf(rs.getString("file_type")),
				rs.getLong("size_bytes"),
				DocumentStatus.valueOf(rs.getString("status")),
				rs.getInt("attempt_count"),
				rs.getString("last_error"),
				toInstant(rs.getObject("next_retry_at", OffsetDateTime.class)),
				rs.getInt("chunk_count"),
				toInstant(rs.getObject("created_at", OffsetDateTime.class)),
				toInstant(rs.getObject("updated_at", OffsetDateTime.class)));
	}

	private static Instant toInstant(OffsetDateTime value) {
		return value == null ? null : value.toInstant();
	}
}
