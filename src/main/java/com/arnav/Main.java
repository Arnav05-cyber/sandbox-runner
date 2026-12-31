package com.arnav;

import com.arnav.model.ExecutionRequest;
import com.arnav.model.Job;
import com.arnav.model.STATUS;
import com.arnav.repository.JobRepository;
import com.arnav.worker.WorkerLoop;
import com.arnav.worker.runtime.DockerExecutor;

import java.sql.Connection;
import java.util.Optional;
import java.util.TimeZone;
import java.util.UUID;

public class Main {

    public static void main(String[] args) throws Exception {

        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        Database database = new Database();
        JobRepository jobRepository = new JobRepository();
        DockerExecutor dockerExecutor = new DockerExecutor();

        // 1. Insert a test job into Postgres
        ExecutionRequest request = new ExecutionRequest(
                "print('Hello from Sandbox Runner!')\nprint(2 + 2)",
                128L,
                1.0,
                10L
        );

        UUID jobId;
        try (Connection conn = database.getConnection()) {
            jobId = jobRepository.createJob(request, conn);
        }
        System.out.println("Created job: " + jobId);

        // 2. Start WorkerLoop on a background thread
        WorkerLoop worker = new WorkerLoop(jobRepository, dockerExecutor, database);
        Thread workerThread = new Thread(worker, "worker-1");
        workerThread.start();

        // 3. Register graceful shutdown hook
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            System.out.println("Shutting down worker...");
            worker.stop();
            workerThread.interrupt();
            try {
                workerThread.join(5000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }));

        // 4. Poll until the job finishes so we can inspect the output
        while (true) {
            try (Connection conn = database.getConnection()) {
                Optional<Job> maybeJob = jobRepository.getJob(jobId, conn);
                if (maybeJob.isPresent()) {
                    Job job = maybeJob.get();
                    if (job.status() != STATUS.PENDING && job.status() != STATUS.RUNNING) {
                        System.out.println("=== Job Finished ===");
                        System.out.println("Status:   " + job.status());
                        System.out.println("ExitCode: " + job.exitCode());
                        System.out.println("Duration: " + job.durationMs() + " ms");
                        System.out.println("Stdout:\n" + job.stdout());
                        System.out.println("Stderr:\n" + job.stderr());
                        break;
                    }
                }
            }
            Thread.sleep(500);
        }

        // 5. Stop the worker cleanly
        worker.stop();
        workerThread.interrupt();
        workerThread.join(5000);
    }
}