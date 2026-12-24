package com.docqa.pipeline;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class BackoffTest {

	private final Backoff backoff = new Backoff(Duration.ofSeconds(30), Duration.ofMinutes(10));

	@Test
	void doublesFromTheBase() {
		assertThat(backoff.delaySeconds(1)).isEqualTo(30);
		assertThat(backoff.delaySeconds(2)).isEqualTo(60);
		assertThat(backoff.delaySeconds(3)).isEqualTo(120);
		assertThat(backoff.delaySeconds(4)).isEqualTo(240);
		assertThat(backoff.delaySeconds(5)).isEqualTo(480);
	}

	@Test
	void stopsAtTheCap() {
		assertThat(backoff.delaySeconds(6)).isEqualTo(600);
		assertThat(backoff.delaySeconds(7)).isEqualTo(600);
	}

	@Test
	void veryLargeAttemptDoesNotOverflow() {
		assertThat(backoff.delaySeconds(64)).isEqualTo(600);
		assertThat(backoff.delaySeconds(Integer.MAX_VALUE)).isEqualTo(600);
	}

	@Test
	void zeroBaseMeansRetryImmediately() {
		assertThat(new Backoff(Duration.ZERO, Duration.ofMinutes(10)).delaySeconds(3)).isZero();
	}
}
