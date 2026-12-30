package com.deployx.controlplane.service;

import com.deployx.controlplane.dto.LogBatchRequest;
import com.deployx.controlplane.dto.LogIngestResponse;
import com.deployx.controlplane.dto.LogIngestResponse.LogStreamEvent;
import com.deployx.controlplane.entity.BuildLog;
import com.deployx.controlplane.entity.Deployment;
import com.deployx.controlplane.exception.ResourceNotFoundException;
import com.deployx.controlplane.repository.BuildLogRepository;
import com.deployx.controlplane.repository.DeploymentRepository;
import java.io.IOException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@Service
public class DeploymentLogService {

    private static final Logger log = LoggerFactory.getLogger(DeploymentLogService.class);
    private static final Set<String> TERMINAL_STATUSES = Set.of("LIVE", "FAILED");

    private final DeploymentRepository deploymentRepository;
    private final BuildLogRepository buildLogRepository;
    private final int replayLimit;
    private final long sseTimeoutMs;
    private final Map<UUID, CopyOnWriteArrayList<LogSubscriber>> subscribers = new ConcurrentHashMap<>();

    public DeploymentLogService(
            DeploymentRepository deploymentRepository,
            BuildLogRepository buildLogRepository,
            @Value("${deployx.logs.replay-limit:2000}") int replayLimit,
            @Value("${deployx.logs.sse-timeout-ms:1800000}") long sseTimeoutMs) {
        this.deploymentRepository = deploymentRepository;
        this.buildLogRepository = buildLogRepository;
        this.replayLimit = replayLimit;
        this.sseTimeoutMs = sseTimeoutMs;
    }

    @Transactional
    public LogIngestResponse ingest(UUID deploymentId, LogBatchRequest request) {
        Deployment deployment = deploymentRepository.findById(deploymentId)
                .orElseThrow(() -> new ResourceNotFoundException("Deployment not found: " + deploymentId));

        List<LogBatchRequest.LogLineInput> orderedInputs = new ArrayList<>(request.lines());
        orderedInputs.sort(Comparator.comparingInt(LogBatchRequest.LogLineInput::sequence));

        Set<Integer> requestedSequences = new HashSet<>();
        for (LogBatchRequest.LogLineInput input : orderedInputs) {
            requestedSequences.add(input.sequence());
        }

        Set<Integer> existingSequences = requestedSequences.isEmpty()
                ? Set.of()
                : buildLogRepository.findExistingSequences(deploymentId, requestedSequences);

        List<BuildLog> toSave = new ArrayList<>();
        Set<Integer> seenInBatch = new HashSet<>();
        for (LogBatchRequest.LogLineInput input : orderedInputs) {
            int seq = input.sequence();
            if (existingSequences.contains(seq) || !seenInBatch.add(seq)) {
                continue;
            }
            OffsetDateTime timestamp = input.timestamp() != null ? input.timestamp() : OffsetDateTime.now();
            toSave.add(new BuildLog(deployment, seq, input.line(), timestamp));
        }

        List<LogStreamEvent> eventsToBroadcast = new ArrayList<>();
        if (!toSave.isEmpty()) {
            List<BuildLog> saved = buildLogRepository.saveAll(toSave);
            for (BuildLog entry : saved) {
                eventsToBroadcast.add(LogStreamEvent.line(
                        entry.getSequence(),
                        entry.getCreatedAt().toString(),
                        entry.getMessage()
                ));
            }
        }

        boolean done = request.done();
        Runnable broadcastAction = () -> {
            for (LogStreamEvent event : eventsToBroadcast) {
                broadcast(deploymentId, event);
            }
            if (done) {
                broadcastDone(deploymentId);
            }
        };

        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    broadcastAction.run();
                }
            });
        } else {
            broadcastAction.run();
        }

        return new LogIngestResponse(deploymentId, eventsToBroadcast.size(), done);
    }

    public void notifyComplete(UUID deploymentId) {
        broadcastDone(deploymentId);
    }

    @Transactional(readOnly = true)
    public SseEmitter streamLogs(UUID deploymentId, int fromSequence) {
        Deployment deployment = deploymentRepository.findById(deploymentId)
                .orElseThrow(() -> new ResourceNotFoundException("Deployment not found: " + deploymentId));

        SseEmitter emitter = new SseEmitter(sseTimeoutMs);
        LogSubscriber subscriber = new LogSubscriber(deploymentId, emitter, fromSequence);
        subscribers.computeIfAbsent(deploymentId, ignored -> new CopyOnWriteArrayList<>()).add(subscriber);

        emitter.onCompletion(() -> removeSubscriber(deploymentId, subscriber));
        emitter.onTimeout(() -> {
            removeSubscriber(deploymentId, subscriber);
            emitter.complete();
        });
        emitter.onError(ex -> removeSubscriber(deploymentId, subscriber));

        // On full replay (fromSequence < 0), fetch the latest replayLimit rows so completion/failure
        // tail lines are never eclipsed by early build or pull output.
        List<BuildLog> replayed;
        if (fromSequence < 0) {
            List<BuildLog> latest = new ArrayList<>(
                    buildLogRepository.findByDeploymentIdAndSequenceGreaterThanOrderBySequenceDesc(
                            deploymentId,
                            fromSequence,
                            PageRequest.of(0, replayLimit)
                    )
            );
            Collections.reverse(latest);
            replayed = latest;
        } else {
            replayed = buildLogRepository.findByDeploymentIdAndSequenceGreaterThanOrderBySequenceAsc(
                    deploymentId,
                    fromSequence,
                    PageRequest.of(0, replayLimit)
            );
        }

        List<LogStreamEvent> replayEvents = replayed.stream()
                .map(entry -> LogStreamEvent.line(
                        entry.getSequence(),
                        entry.getCreatedAt().toString(),
                        entry.getMessage()
                ))
                .toList();

        boolean alreadyTerminal = TERMINAL_STATUSES.contains(deployment.getStatus());
        subscriber.finishReplay(replayEvents, alreadyTerminal);
        if (subscriber.isClosed()) {
            removeSubscriber(deploymentId, subscriber);
        }

        return emitter;
    }

    private void broadcast(UUID deploymentId, LogStreamEvent event) {
        List<LogSubscriber> deploymentSubscribers = subscribers.get(deploymentId);
        if (deploymentSubscribers == null || deploymentSubscribers.isEmpty()) {
            return;
        }
        for (LogSubscriber subscriber : deploymentSubscribers) {
            subscriber.enqueueOrSend(event);
            if (subscriber.isClosed()) {
                removeSubscriber(deploymentId, subscriber);
            }
        }
    }

    private void broadcastDone(UUID deploymentId) {
        List<LogSubscriber> deploymentSubscribers = subscribers.get(deploymentId);
        if (deploymentSubscribers == null || deploymentSubscribers.isEmpty()) {
            return;
        }
        for (LogSubscriber subscriber : deploymentSubscribers) {
            subscriber.enqueueOrComplete();
            if (subscriber.isClosed()) {
                removeSubscriber(deploymentId, subscriber);
            }
        }
    }

    private void removeSubscriber(UUID deploymentId, LogSubscriber subscriber) {
        subscribers.computeIfPresent(deploymentId, (id, list) -> {
            list.remove(subscriber);
            return list.isEmpty() ? null : list;
        });
    }

    private static final class LogSubscriber {

        private final UUID deploymentId;
        private final SseEmitter emitter;
        private int lastSentSequence;
        private boolean replaying = true;
        private boolean pendingDone = false;
        private boolean closed = false;
        private final List<LogStreamEvent> pending = new ArrayList<>();

        LogSubscriber(UUID deploymentId, SseEmitter emitter, int fromSequence) {
            this.deploymentId = deploymentId;
            this.emitter = emitter;
            this.lastSentSequence = fromSequence;
        }

        synchronized void enqueueOrSend(LogStreamEvent event) {
            if (closed) {
                return;
            }
            if (replaying) {
                pending.add(event);
                return;
            }
            sendLineIfNew(event);
        }

        synchronized void enqueueOrComplete() {
            if (closed) {
                return;
            }
            if (replaying) {
                pendingDone = true;
                return;
            }
            sendDoneAndComplete();
        }

        synchronized void finishReplay(List<LogStreamEvent> replayEvents, boolean alreadyTerminal) {
            for (LogStreamEvent event : replayEvents) {
                if (closed) {
                    return;
                }
                sendLineIfNew(event);
            }
            for (LogStreamEvent event : pending) {
                if (closed) {
                    return;
                }
                sendLineIfNew(event);
            }
            pending.clear();
            replaying = false;

            if (pendingDone || alreadyTerminal) {
                sendDoneAndComplete();
            }
        }

        synchronized boolean isClosed() {
            return closed;
        }

        private void sendLineIfNew(LogStreamEvent event) {
            if (event.sequence() <= lastSentSequence) {
                return;
            }
            try {
                emitter.send(SseEmitter.event()
                        .id(String.valueOf(event.sequence()))
                        .name("log")
                        .data(event, MediaType.APPLICATION_JSON));
                lastSentSequence = event.sequence();
            } catch (IOException | IllegalStateException ex) {
                log.debug("Closing SSE subscriber for deployment {}: {}", deploymentId, ex.getMessage());
                closed = true;
            }
        }

        private void sendDoneAndComplete() {
            if (closed) {
                return;
            }
            try {
                emitter.send(SseEmitter.event()
                        .name("done")
                        .data(LogStreamEvent.completed(), MediaType.APPLICATION_JSON));
                emitter.complete();
            } catch (IOException | IllegalStateException ex) {
                log.debug("Failed to send SSE done event for deployment {}: {}", deploymentId, ex.getMessage());
            } finally {
                closed = true;
            }
        }
    }
}
