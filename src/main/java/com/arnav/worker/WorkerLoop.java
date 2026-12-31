package com.arnav.worker;

import com.arnav.Database;
import com.arnav.model.ExecutionRequest;
import com.arnav.model.ExecutionResult;
import com.arnav.model.Job;
import com.arnav.repository.JobRepository;
import com.arnav.worker.runtime.DockerExecutor;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.Optional;

public class WorkerLoop implements Runnable {

    private final JobRepository jobRepository;
    private final DockerExecutor dockerExecutor;
    private final Database database;
    private volatile boolean running = true;

    public WorkerLoop(JobRepository jobRepository, DockerExecutor dockerExecutor, Database database) {
        this.jobRepository = jobRepository;
        this.dockerExecutor = dockerExecutor;
        this.database = database;
    }

    public void stop() {
        running = false;
    }

    @Override
    public void run() {
        while (running && !Thread.currentThread().isInterrupted()) {
            try {
                Optional<Job> maybeJob;
                try (Connection conn = database.getConnection()) {
                    maybeJob = jobRepository.claimNextJob(conn);
                }

                if (maybeJob.isEmpty()) {
                    Thread.sleep(200);
                    continue;
                }

                Job job = maybeJob.get();
                ExecutionRequest request = toExecutionRequest(job);
                ExecutionResult result = dockerExecutor.executePython(request);

                try (Connection conn = database.getConnection()) {
                    jobRepository.completeJob(job.id(), result, conn);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            } catch (SQLException e) {
                System.err.println("Database error in WorkerLoop: " + e.getMessage());
                try {
                    Thread.sleep(1000);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    break;
                }
            } catch (Exception e) {
                System.err.println("Unexpected error in WorkerLoop: " + e.getMessage());
            }
        }
    }

    private ExecutionRequest toExecutionRequest(Job job) {
        return new ExecutionRequest(
                job.code(),
                job.memoryLimitMb(),
                job.cpuCores(),
                job.timeoutSeconds()
        );
    }
}