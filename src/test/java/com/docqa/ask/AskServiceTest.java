package com.docqa.ask;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.docqa.ai.AiUnavailableException;
import com.docqa.ai.ChatClient;
import com.docqa.ai.EmbeddingClient;
import com.docqa.config.DocQaProperties;
import com.docqa.document.DocumentRepository;
import com.docqa.document.DocumentStatus;
import com.docqa.dto.AskRequest;
import com.docqa.dto.AskResponse;
import com.docqa.error.DocumentNotFoundException;
import com.docqa.error.DocumentNotReadyException;
import com.docqa.mapper.CitationMapper;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class AskServiceTest {

	private static final float[] QUERY = {0.1f, 0.2f, 0.3f};
	private static final double MAX_DISTANCE = 1 - 0.55;

	@Mock
	private DocumentRepository documents;

	@Mock
	private ChunkSearchRepository search;

	@Mock
	private EmbeddingClient embeddings;

	@Mock
	private ChatClient chat;

	@Spy
	private CitationMapper citationMapper = new CitationMapper();

	private AskService service;

	@BeforeEach
	void setUp() {
		service = new AskService(documents, search, embeddings, chat, citationMapper, properties());
	}

	@Test
	void questionWithoutIdsSearchesEveryReadyDocument() {
		when(documents.anyReady()).thenReturn(true);
		when(embeddings.embed(List.of("search_query: How many vacation days?"))).thenReturn(List.<float[]>of(QUERY));
		ChunkMatch match = match(UUID.randomUUID(), "Vacation is 20 days.");
		when(search.search(QUERY, null, 5, MAX_DISTANCE)).thenReturn(List.of(match));
		when(chat.complete(eq(PromptBuilder.SYSTEM_MESSAGE), anyString())).thenReturn("Vacation is 20 days [1].");

		AskResponse response = service.ask(new AskRequest("  How many vacation days?  ", null));

		assertThat(response.answer()).isEqualTo("Vacation is 20 days [1].");
		assertThat(response.citations()).singleElement().satisfies(citation -> {
			assertThat(citation.source()).isEqualTo(1);
			assertThat(citation.documentId()).isEqualTo(match.documentId());
		});
		assertThat(response.notReadyDocumentIds()).isEmpty();
	}

	@Test
	void citationsFollowTheOrderTheModelCitedThem() {
		when(documents.anyReady()).thenReturn(true);
		when(embeddings.embed(any())).thenReturn(List.<float[]>of(QUERY));
		ChunkMatch first = match(UUID.randomUUID(), "One.");
		ChunkMatch second = match(UUID.randomUUID(), "Two.");
		when(search.search(any(), isNull(), anyInt(), any(Double.class))).thenReturn(List.of(first, second));
		when(chat.complete(any(), any())).thenReturn("Two [2]. One [1].");

		AskResponse response = service.ask(new AskRequest("Question?", List.of()));

		assertThat(response.citations()).extracting(c -> c.documentId()).containsExactly(second.documentId(), first.documentId());
		assertThat(response.citations()).extracting(c -> c.source()).containsExactly(2, 1);
	}

	@Test
	void noReadyDocumentAtAllIsNotReadyAndCallsNoAi() {
		when(documents.anyReady()).thenReturn(false);

		assertThatThrownBy(() -> service.ask(new AskRequest("Question?", null))).isInstanceOf(DocumentNotReadyException.class);
		verifyNoInteractions(embeddings, chat, search);
	}

	@Test
	void unknownIdIsNotFoundAndCallsNoAi() {
		UUID known = UUID.randomUUID();
		UUID unknown = UUID.randomUUID();
		when(documents.findStatuses(any())).thenReturn(Map.of(known, DocumentStatus.READY));

		assertThatThrownBy(() -> service.ask(new AskRequest("Question?", List.of(known.toString(), unknown.toString()))))
				.isInstanceOf(DocumentNotFoundException.class);
		verifyNoInteractions(embeddings, chat, search);
	}

	@Test
	void malformedOrNullIdIsNotFound() {
		assertThatThrownBy(() -> service.ask(new AskRequest("Question?", List.of("not-a-uuid"))))
				.isInstanceOf(DocumentNotFoundException.class);
		assertThatThrownBy(() -> service.ask(new AskRequest("Question?", Arrays.asList((String) null))))
				.isInstanceOf(DocumentNotFoundException.class);
		verifyNoInteractions(documents, embeddings, chat, search);
	}

	@Test
	void namedDocumentsThatAreNotReadyAreNotReady() {
		UUID uploaded = UUID.randomUUID();
		UUID dead = UUID.randomUUID();
		when(documents.findStatuses(any())).thenReturn(Map.of(uploaded, DocumentStatus.UPLOADED, dead, DocumentStatus.DEAD));

		assertThatThrownBy(() -> service.ask(new AskRequest("Question?", List.of(uploaded.toString(), dead.toString()))))
				.isInstanceOf(DocumentNotReadyException.class);
		verifyNoInteractions(embeddings, chat, search);
	}

	@Test
	void mixedScopeSearchesOnlyReadyDocumentsAndListsTheOthers() {
		UUID ready = UUID.randomUUID();
		UUID embedding = UUID.randomUUID();
		when(documents.findStatuses(any())).thenReturn(Map.of(ready, DocumentStatus.READY, embedding, DocumentStatus.EMBEDDING));
		when(embeddings.embed(any())).thenReturn(List.<float[]>of(QUERY));
		when(search.search(QUERY, List.of(ready), 5, MAX_DISTANCE)).thenReturn(List.of(match(ready, "Vacation is 20 days.")));
		when(chat.complete(any(), any())).thenReturn("Twenty [1].");

		AskResponse response = service.ask(new AskRequest("Question?", List.of(ready.toString(), embedding.toString(), ready.toString())));

		assertThat(response.notReadyDocumentIds()).containsExactly(embedding);
		assertThat(response.citations()).singleElement().extracting(c -> c.documentId()).isEqualTo(ready);
	}

	@Test
	void nothingAboveTheCutoffIsNotFoundWithoutCallingTheChatModel() {
		when(documents.anyReady()).thenReturn(true);
		when(embeddings.embed(any())).thenReturn(List.<float[]>of(QUERY));
		when(search.search(any(), any(), anyInt(), any(Double.class))).thenReturn(List.of());

		AskResponse response = service.ask(new AskRequest("Capital of France?", null));

		assertThat(response.answer()).isEqualTo(AskService.NOT_FOUND_ANSWER);
		assertThat(response.citations()).isEmpty();
		verify(chat, never()).complete(any(), any());
	}

	@Test
	void modelSayingNotFoundIsNotFound() {
		when(documents.anyReady()).thenReturn(true);
		when(embeddings.embed(any())).thenReturn(List.<float[]>of(QUERY));
		when(search.search(any(), any(), anyInt(), any(Double.class))).thenReturn(List.of(match(UUID.randomUUID(), "Parking.")));
		when(chat.complete(any(), any())).thenReturn("NOT_FOUND");

		AskResponse response = service.ask(new AskRequest("Vacation?", null));

		assertThat(response.answer()).isEqualTo(AskService.NOT_FOUND_ANSWER);
		assertThat(response.citations()).isEmpty();
	}

	@Test
	void uncitedAnswerIsNotFound() {
		when(documents.anyReady()).thenReturn(true);
		when(embeddings.embed(any())).thenReturn(List.<float[]>of(QUERY));
		when(search.search(any(), any(), anyInt(), any(Double.class))).thenReturn(List.of(match(UUID.randomUUID(), "Parking.")));
		when(chat.complete(any(), any())).thenReturn("Probably 25 days, like most companies.");

		assertThat(service.ask(new AskRequest("Vacation?", null)).answer()).isEqualTo(AskService.NOT_FOUND_ANSWER);
	}

	@Test
	void aiFailurePropagates() {
		when(documents.anyReady()).thenReturn(true);
		when(embeddings.embed(any())).thenThrow(new AiUnavailableException("Embedding call failed: refused"));

		assertThatThrownBy(() -> service.ask(new AskRequest("Vacation?", null))).isInstanceOf(AiUnavailableException.class);
		verifyNoInteractions(chat);
	}

	private static ChunkMatch match(UUID documentId, String content) {
		return new ChunkMatch(documentId, "handbook.md", 0, null, null, content, 0.8);
	}

	private static DocQaProperties properties() {
		return new DocQaProperties(
				"key",
				new DocQaProperties.Worker(false, 2, Duration.ofSeconds(2), Duration.ofMinutes(5), 5, Duration.ofSeconds(30), Duration.ofMinutes(10)),
				new DocQaProperties.Chunking(500, 80),
				new DocQaProperties.Retrieval(5, 0.55),
				new DocQaProperties.Ai(
						"http://localhost/v1",
						"",
						Duration.ofSeconds(5),
						new DocQaProperties.Ai.Embedding("nomic-embed-text", 768, 32, Duration.ofSeconds(60), "search_document: ", "search_query: "),
						new DocQaProperties.Ai.Chat("llama3.2:3b", Duration.ofSeconds(120), 1024)));
	}
}
