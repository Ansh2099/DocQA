package com.docqa.pipeline;

import com.docqa.config.DocQaProperties;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

@Component
public class Backoff {

	private final long baseSeconds;
	private final long capSeconds;

	@Autowired
	public Backoff(DocQaProperties properties) {
		this(properties.worker().backoffBase(), properties.worker().backoffCap());
	}

	Backoff(Duration base, Duration cap) {
		this.baseSeconds = base.toSeconds();
		this.capSeconds = cap.toSeconds();
	}

	public long delaySeconds(int attempt) {
		int doublings = Math.max(attempt - 1, 0);
		if (doublings >= 31) {
			return capSeconds;
		}
		return Math.min(baseSeconds * (1L << doublings), capSeconds);
	}
}
