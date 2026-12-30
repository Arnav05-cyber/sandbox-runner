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
import com.github.dockerjava.core.DockerClientConfig;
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

class DockerExecuter implements AutoCloseable{

    private static final String IMAGE = "python:3.11-slim";
    private final DockerClient dockerClient;

    public DockerExecuter() {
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

            HostConfig hostConfig = HostConfig.newHostConfig()
                    .withBinds(readOnlyBind)
                    .withMemory(executionRequest.memoryLimitMb() * 1024 * 1024)
                    .withMemorySwap(executionRequest.memoryLimitMb() * 1024 * 1024)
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

            StringBuilder stdout = new StringBuilder();
            StringBuilder stderr = new StringBuilder();

            ResultCallback.Adapter<Frame> logCallback = new ResultCallback.Adapter<>() {
                @Override
                public void onNext(Frame frame) {
                    String payload = new String(frame.getPayload(), StandardCharsets.UTF_8);
                    if (frame.getStreamType() == StreamType.STDOUT) {
                        stdout.append(payload);
                    } else if (frame.getStreamType() == StreamType.STDERR) {
                        stderr.append(payload);
                    }
                }
            };

            dockerClient.logContainerCmd(containerId)
                    .withStdOut(true)
                    .withStdErr(true)
                    .withFollowStream(true)
                    .exec(logCallback);

            WaitContainerResultCallback waitCallback = new WaitContainerResultCallback();
            dockerClient.waitContainerCmd(containerId).exec(waitCallback);

            Integer exitCode = 0;
            boolean timedOut = false;
            STATUS status;
            try {
                exitCode = waitCallback.awaitStatusCode(executionRequest.timeoutSeconds(), TimeUnit.SECONDS);

                if (exitCode == 0) {
                    status = STATUS.SUCCESS;
                }

                else if (exitCode == 137 || isOomKilled(containerName)) {
                    status = STATUS.OOM_KILLED;
                }
                else {
                    status = STATUS.ERROR;
                }
            } catch (Exception e) {
                timedOut = true;
                status = STATUS.TIMED_OUT;
                try {
                    dockerClient.killContainerCmd(containerId).exec();
                } catch (Exception ignored) {}
            }

            logCallback.awaitCompletion(1, TimeUnit.SECONDS);

            long duration = System.currentTimeMillis() - startTime;
            return new ExecutionResult(
                    exitCode != null ? exitCode: -1,
                    stdout.toString(),
                    stderr.toString(),
                    timedOut,
                    duration,
                    status
            );
        } catch (IOException e){
            throw new RuntimeException(e);
        } catch (InterruptedException e){
            Thread.currentThread().interrupt();
            throw new RuntimeException(e);
        } finally {
            if (containerId != null) {
                try {
                    dockerClient.removeContainerCmd(containerId).withForce(true).exec();
                } catch (Exception ignored) {}
            }
            deleteTempDir(tempDir);
        }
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

    private boolean isOomKilled(String containerName) {
        try {
            var state = dockerClient.inspectContainerCmd(containerName).exec().getState();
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