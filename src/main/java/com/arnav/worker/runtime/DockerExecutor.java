package com.arnav.worker.runtime;

import com.arnav.model.ExecutionRequest;
import com.arnav.model.ExecutionResult;
import com.arnav.model.STATUS;
import com.github.dockerjava.api.DockerClient;
import com.github.dockerjava.api.async.ResultCallback;
import com.github.dockerjava.api.command.CreateContainerResponse;
import com.github.dockerjava.api.command.WaitContainerResultCallback;
import com.github.dockerjava.api.model.*;
import com.github.dockerjava.core.DefaultDockerClientConfig;
import com.github.dockerjava.core.DockerClientImpl;
import com.github.dockerjava.httpclient5.ApacheDockerHttpClient;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Comparator;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

public class DockerExecutor implements AutoCloseable {

    private static final String IMAGE = "python:3.11-slim";
    private static final int MAX_OUTPUT_CHARS = 64 * 1024; // 64 KB cap per stream
    private final DockerClient dockerClient;

    public DockerExecutor() {
        var config = DefaultDockerClientConfig.createDefaultConfigBuilder().build();
        var httpClient = new ApacheDockerHttpClient.Builder()
                .dockerHost(config.getDockerHost())
                .sslConfig(config.getSSLConfig())
                .connectionTimeout(Duration.ofSeconds(10))
                .responseTimeout(Duration.ofSeconds(30))
                .build();

        this.dockerClient = DockerClientImpl.getInstance(config, httpClient);
    }

    public ExecutionResult executePython(ExecutionRequest executionRequest) {
        Path tempDir = null;
        String containerId = null;
        long startTime = System.currentTimeMillis();

        String runId = UUID.randomUUID().toString();
        String containerName = "sandbox-" + runId;

        ResultCallback.Adapter<Frame> logCallback = null;
        WaitContainerResultCallback waitCallback = null;

        try {
            tempDir = Path.of(System.getProperty("java.io.tmpdir"), containerName);
            Files.createDirectories(tempDir);

            Path scriptFile = tempDir.resolve("script.py");
            Files.writeString(scriptFile, executionRequest.code(), StandardCharsets.UTF_8);

            Bind readOnlyBind = new Bind(
                    tempDir.toAbsolutePath().toString(),
                    new Volume("/app"),
                    AccessMode.ro
            );

            long memoryBytes = executionRequest.memoryLimitMb() * 1024L * 1024L;

            HostConfig hostConfig = HostConfig.newHostConfig()
                    .withBinds(readOnlyBind)
                    .withMemory(memoryBytes)
                    .withMemorySwap(memoryBytes)
                    .withNanoCPUs((long) (executionRequest.cpuCores() * 1_000_000_000L))
                    .withPidsLimit(64L)
                    .withNetworkMode("none")
                    .withReadonlyRootfs(true);

            CreateContainerResponse container = dockerClient.createContainerCmd(IMAGE)
                    .withName(containerName)
                    .withCmd("python3", "-B", "/app/script.py")
                    .withHostConfig(hostConfig)
                    .exec();

            containerId = container.getId();
            dockerClient.startContainerCmd(containerId).exec();

            StringBuffer stdout = new StringBuffer();
            StringBuffer stderr = new StringBuffer();

            logCallback = new ResultCallback.Adapter<>() {
                @Override
                public void onNext(Frame frame) {
                    String payload = new String(frame.getPayload(), StandardCharsets.UTF_8);
                    if (frame.getStreamType() == StreamType.STDOUT) {
                        appendBounded(stdout, payload);
                    } else if (frame.getStreamType() == StreamType.STDERR) {
                        appendBounded(stderr, payload);
                    }
                }
            };

            dockerClient.logContainerCmd(containerId)
                    .withStdOut(true)
                    .withStdErr(true)
                    .withFollowStream(true)
                    .exec(logCallback);

            waitCallback = new WaitContainerResultCallback();
            dockerClient.waitContainerCmd(containerId).exec(waitCallback);

            Integer exitCode;
            boolean timedOut = false;
            STATUS status;

            boolean exited = waitCallback.awaitCompletion(executionRequest.timeoutSeconds(), TimeUnit.SECONDS);

            if (!exited) {
                timedOut = true;
                status = STATUS.TIMED_OUT;
                exitCode = 137;
                try {
                    dockerClient.killContainerCmd(containerId).exec();
                } catch (Exception ignored) {
                    // Container may have already exited right between timeout and kill
                }
            } else {
                exitCode = waitCallback.awaitStatusCode();
                if (exitCode == 0) {
                    status = STATUS.COMPLETED;
                } else if (exitCode == 137 || isOomKilled(containerId)) {
                    status = STATUS.OOM_KILLED;
                } else {
                    status = STATUS.FAILED;
                }
            }

            logCallback.awaitCompletion(1, TimeUnit.SECONDS);

            long duration = System.currentTimeMillis() - startTime;
            return new ExecutionResult(
                    exitCode != null ? exitCode : -1,
                    stdout.toString(),
                    stderr.toString(),
                    timedOut,
                    duration,
                    status
            );
        } catch (IOException e) {
            throw new RuntimeException("Failed to prepare sandbox workspace", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RuntimeException("Sandbox execution interrupted", e);
        } finally {
            closeQuietly(logCallback);
            closeQuietly(waitCallback);
            if (containerId != null) {
                try {
                    dockerClient.removeContainerCmd(containerId).withForce(true).exec();
                } catch (Exception ignored) {}
            }
            deleteTempDir(tempDir);
        }
    }

    private void appendBounded(StringBuffer buffer, String chunk) {
        int remaining = MAX_OUTPUT_CHARS - buffer.length();
        if (remaining <= 0) {
            return;
        }
        if (chunk.length() <= remaining) {
            buffer.append(chunk);
        } else {
            buffer.append(chunk, 0, remaining).append("\n...[truncated]");
        }
    }

    private void closeQuietly(ResultCallback<?> callback) {
        if (callback == null) return;
        try {
            callback.close();
        } catch (IOException ignored) {}
    }

    private void deleteTempDir(Path tempDir) {
        if (tempDir == null) return;
        try (var walk = Files.walk(tempDir)) {
            walk.sorted(Comparator.reverseOrder())
                    .forEach(path -> {
                        try {
                            Files.deleteIfExists(path);
                        } catch (IOException ignored) {}
                    });
        } catch (IOException ignored) {}
    }

    private boolean isOomKilled(String containerId) {
        try {
            var state = dockerClient.inspectContainerCmd(containerId).exec().getState();
            return Boolean.TRUE.equals(state.getOOMKilled());
        } catch (Exception e) {
            return false;
        }
    }

    @Override
    public void close() throws Exception {
        dockerClient.close();
    }
}