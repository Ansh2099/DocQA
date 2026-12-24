package com.docqa.ask;

import com.docqa.dto.AskRequest;
import com.docqa.dto.AskResponse;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class AskController {

	private final AskService askService;

	public AskController(AskService askService) {
		this.askService = askService;
	}

	@PostMapping("/ask")
	public AskResponse ask(@Valid @RequestBody AskRequest request) {
		return askService.ask(request);
	}
}
