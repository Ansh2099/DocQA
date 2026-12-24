package com.docqa.pipeline;

import java.util.UUID;

public record Claim(UUID documentId, int attempt, UUID leaseToken) {
}
