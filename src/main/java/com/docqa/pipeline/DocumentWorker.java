package com.docqa.pipeline;

import com.docqa.config.DocQaProperties;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.stereotype.Component;

@Component
public class DocumentWorker {

	private static final Logger log = LoggerFactory.getLogger(DocumentWorker.class);

	private final LeaseRepository leases;
	private final DocumentProcessor processor;
	private final TaskExecutor executor;
	private final Semaphore slots;
	private final String workerId = "worker-" + UUID.randomUUID().toString().substring(0, 8);

	public DocumentWorker(LeaseRepository leases, DocumentProcessor processor,
			@Qualifier("documentWorkerExecutor") TaskExecutor executor, DocQaProperties properties) {
		this.leases = leases;
		this.processor = processor;
		this.executor = executor;
		this.slots = new Semaphore(properties.worker().concurrency());
	}

	public void pollOnce() {
		try {
			int swept = leases.sweepExhaustedLeases();
			if (swept > 0) {
				log.warn("workerId={} marked {} documents Dead after their final lease expired", workerId, swept);
			}
		}
		catch (RuntimeException e) {
			log.error("workerId={} lease sweep failed", workerId, e);
			return;
		}
		while (slots.tryAcquire()) {
			Optional<Claim> claimed;
			try {
				claimed = leases.claimNext();
			}
			catch (RuntimeException e) {
				slots.release();
				log.error("workerId={} claim failed", workerId, e);
				return;
			}
			if (claimed.isEmpty()) {
				slots.release();
				return;
			}
			Claim claim = claimed.get();
			log.info("documentId={} attempt={} workerId={} claimed", claim.documentId(), claim.attempt(), workerId);
			try {
				executor.execute(() -> {
					try {
						processor.process(claim, workerId);
					}
					finally {
						slots.release();
					}
				});
			}
			catch (TaskRejectedException e) {
				slots.release();
				log.warn("documentId={} attempt={} workerId={} rejected by the executor; the lease will expire", claim.documentId(), claim.attempt(), workerId);
				return;
			}
		}
	}
}
