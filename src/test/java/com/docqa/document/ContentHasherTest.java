package com.docqa.document;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class ContentHasherTest {

	@Test
	void hashesKnownValue() {
		assertThat(ContentHasher.sha256Hex("abc".getBytes(StandardCharsets.US_ASCII)))
				.isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
	}

	@Test
	void hashesEmptyContent() {
		assertThat(ContentHasher.sha256Hex(new byte[0]))
				.isEqualTo("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855");
	}

	@Test
	void oneChangedByteGivesADifferentHash() {
		assertThat(ContentHasher.sha256Hex("abd".getBytes(StandardCharsets.US_ASCII)))
				.isNotEqualTo(ContentHasher.sha256Hex("abc".getBytes(StandardCharsets.US_ASCII)));
	}
}
