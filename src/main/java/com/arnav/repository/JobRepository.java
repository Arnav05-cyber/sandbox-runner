package com.arnav.repository;

import com.arnav.model.ExecutionRequest;
import com.arnav.model.ExecutionResult;
import com.arnav.model.Job;
import com.arnav.model.STATUS;

import java.sql.*;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;


public class JobRepository {

    public UUID createJob(ExecutionRequest request, Connection connection) throws SQLException {
        String sql = """
                INSERT INTO jobs(id, code, memory_limit_mb, cpu_cores, timeout_seconds, status)
                VALUES(?, ?, ?, ?, ?, ?)
                RETURNING id
                """;

        UUID id = UUID.randomUUID();
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setObject(1, id);
            stmt.setString(2, request.code());
            stmt.setLong(3, request.memoryLimitMb());
            stmt.setDouble(4, request.cpuCores());
            stmt.setLong(5, request.timeoutSeconds());
            stmt.setObject(6, "PENDING", Types.OTHER);

            try (ResultSet rs = stmt.executeQuery()) {
                if (rs.next()) {
                    return rs.getObject("id", UUID.class);
                }
            }
            throw new SQLException("Failed to insert job");
        }
    }

    public Optional<Job> getJob(UUID id, Connection connection) throws SQLException {
        String sql = """
                SELECT id, code, memory_limit_mb, cpu_cores, timeout_seconds, status, stdout, stderr, exit_code, duration_ms, created_at, updated_at, finished_at
                FROM jobs
                WHERE id = ?
                """;

        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setObject(1, id);
            try (ResultSet rs = stmt.executeQuery()) {
                if  (rs.next()) {
                    Job job = new Job(
                            rs.getObject("id", UUID.class),
                            rs.getString("code"),
                            rs.getLong("memory_limit_mb"),
                            rs.getDouble("cpu_cores"),
                            rs.getLong("timeout_seconds"),
                            STATUS.valueOf(rs.getString("status")),
                            rs.getString("stdout"),
                            rs.getString("stderr"),
                            rs.getObject("exit_code", Integer.class),
                            rs.getObject("duration_ms", Long.class),
                            toInstant(rs, "created_at"),
                            toInstant(rs, "updated_at"),
                            toInstant(rs, "finished_at")
                    );
                    return Optional.of(job);
                }
                return Optional.empty();
            }
        }
    }

    private Instant toInstant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime odt = rs.getObject(column, OffsetDateTime.class);
        return odt != null ? odt.toInstant() : null;
    }

    public Optional<Job> claimNextJob(Connection connection) throws SQLException {
        String sql = """
                SELECT * FROM jobs WHERE status = 'PENDING' ORDER BY created_at ASC LIMIT 1 FOR UPDATE SKIP LOCKED
                """;

        String updateSql = """
                UPDATE jobs SET status = 'RUNNING', updated_at = NOW() WHERE id = ? RETURNING *
                """;

        boolean previousAutoCommit = connection.getAutoCommit();
        connection.setAutoCommit(false);

        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            UUID jobId;
            try (ResultSet rs = stmt.executeQuery()) {
                if (!rs.next()) {
                    connection.commit();
                    return Optional.empty();
                }

                jobId = rs.getObject(1, UUID.class);
            }

            try (PreparedStatement updateStmt = connection.prepareStatement(updateSql)) {
                updateStmt.setObject(1, jobId);

                try (ResultSet rs2 = updateStmt.executeQuery()) {
                    rs2.next();
                    Job claimedJob = mapRowToJob(rs2);
                    connection.commit();
                    return Optional.of(claimedJob);
                }
            }
        }catch (SQLException e){
            connection.rollback();
            throw e;
        }finally {
            connection.setAutoCommit(previousAutoCommit);
        }
    }

    private Job mapRowToJob(ResultSet rs) throws SQLException {
        return new Job(
                rs.getObject("id", UUID.class),
                rs.getString("code"),
                rs.getLong("memory_limit_mb"),
                rs.getDouble("cpu_cores"),
                rs.getLong("timeout_seconds"),
                STATUS.valueOf(rs.getString("status")),
                rs.getString("stdout"),
                rs.getString("stderr"),
                rs.getObject("exit_code", Integer.class),
                rs.getObject("duration_ms", Long.class),
                toInstant(rs, "created_at"),
                toInstant(rs, "updated_at"),
                toInstant(rs, "finished_at")
        );
    }

    public void completeJob(UUID id, ExecutionResult result, Connection connection) throws SQLException {

        String sql = """
        UPDATE jobs
        SET status = ?,
            stdout = ?,
            stderr = ?,
            exit_code = ?,
            duration_ms = ?,
            updated_at = NOW(),
            finished_at = NOW()
        WHERE id = ?
        """;

        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setObject(1, result.status().name(), java.sql.Types.OTHER);
            stmt.setString(2, result.stdout());
            stmt.setString(3, result.stderr());
            stmt.setInt(4, result.exitCode());
            stmt.setLong(5, result.durationMs());
            stmt.setObject(6, id);

            stmt.executeUpdate();
        }

    }

}
