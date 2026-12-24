package com.docqa.ask;

import com.docqa.ai.ChatClient;
import com.docqa.ai.EmbeddingClient;
import com.docqa.config.DocQaProperties;
import com.docqa.document.DocumentRepository;
import com.docqa.document.DocumentStatus;
import com.docqa.dto.AskRequest;
import com.docqa.dto.AskResponse;
import com.docqa.dto.CitationResponse;
import com.docqa.error.DocumentNotFoundException;
import com.docqa.error.DocumentNotReadyException;
import com.docqa.mapper.CitationMapper;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;

@Service
public class AskService {

	public static final String NOT_FOUND_ANSWER = "I couldn't find this in your documents.";

	private final DocumentRepository documents;
	private final ChunkSearchRepository search;
	private final EmbeddingClient embeddings;
	private final ChatClient chat;
	private final CitationMapper citationMapper;
	private final int topK;
	private final double maxDistance;
	private final String queryPrefix;

	public AskService(DocumentRepository documents, ChunkSearchRepository search, EmbeddingClient embeddings,
			ChatClient chat, CitationMapper citationMapper, DocQaProperties properties) {
		this.documents = documents;
		this.search = search;
		this.embeddings = embeddings;
		this.chat = chat;
		this.citationMapper = citationMapper;
		this.topK = properties.retrieval().topK();
		this.maxDistance = 1 - properties.retrieval().minSimilarity();
		this.queryPrefix = properties.ai().embedding().queryPrefix();
	}

	public AskResponse ask(AskRequest request) {
		Scope scope = resolveScope(request.documentIds());
		String question = request.question().strip();

		float[] query = embeddings.embed(List.of(queryPrefix + question)).getFirst();
		List<ChunkMatch> matches = search.search(query, scope.readyIds(), topK, maxDistance);
		if (matches.isEmpty()) {
			return notFound(scope);
		}

		String reply = chat.complete(PromptBuilder.SYSTEM_MESSAGE, PromptBuilder.userMessage(matches, question));
		ParsedAnswer parsed = AnswerParser.parse(reply, matches.size());
		if (!parsed.found()) {
			return notFound(scope);
		}

		List<CitationResponse> citations = parsed.cited().stream()
				.map(source -> citationMapper.toResponse(source, matches.get(source - 1)))
				.toList();
		return new AskResponse(parsed.text(), citations, scope.notReadyIds());
	}

	private Scope resolveScope(List<String> documentIds) {
		if (documentIds == null || documentIds.isEmpty()) {
			if (!documents.anyReady()) {
				throw new DocumentNotReadyException();
			}
			return new Scope(null, List.of());
		}
		Set<UUID> ids = new LinkedHashSet<>();
		for (String id : documentIds) {
			ids.add(parseId(id));
		}
		Map<UUID, DocumentStatus> statuses = documents.findStatuses(ids);
		if (statuses.size() < ids.size()) {
			throw new DocumentNotFoundException();
		}
		List<UUID> ready = new ArrayList<>();
		List<UUID> notReady = new ArrayList<>();
		for (UUID id : ids) {
			if (statuses.get(id) == DocumentStatus.READY) {
				ready.add(id);
			}
			else {
				notReady.add(id);
			}
		}
		if (ready.isEmpty()) {
			throw new DocumentNotReadyException();
		}
		return new Scope(ready, notReady);
	}

	private static UUID parseId(String id) {
		if (id == null) {
			throw new DocumentNotFoundException();
		}
		try {
			return UUID.fromString(id);
		}
		catch (IllegalArgumentException e) {
			throw new DocumentNotFoundException();
		}
	}

	private static AskResponse notFound(Scope scope) {
		return new AskResponse(NOT_FOUND_ANSWER, List.of(), scope.notReadyIds());
	}

	private record Scope(List<UUID> readyIds, List<UUID> notReadyIds) {
	}
}
