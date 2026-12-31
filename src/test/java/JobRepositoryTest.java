import com.arnav.model.ExecutionResult;
import com.arnav.model.Job;
import com.arnav.model.STATUS;
import com.arnav.repository.JobRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.*;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

public class JobRepositoryTest {

    private Connection mockConn;
    private PreparedStatement mockStmt;
    private PreparedStatement mockUpdateStmt;
    private ResultSet mockRs;
    private ResultSet mockRs2;
    private JobRepository repo;

    @BeforeEach
    void setUp() {
        mockConn = mock(Connection.class);
        mockStmt = mock(PreparedStatement.class);
        mockUpdateStmt = mock(PreparedStatement.class);
        mockRs = mock(ResultSet.class);
        mockRs2 = mock(ResultSet.class);
        repo = new JobRepository();
    }

    private void stubJobRow(ResultSet rs, UUID id, String status, OffsetDateTime now) throws SQLException {
        when(rs.getObject("id", UUID.class)).thenReturn(id);
        when(rs.getString("code")).thenReturn("print('hi')");
        when(rs.getLong("memory_limit_mb")).thenReturn(128L);
        when(rs.getDouble("cpu_cores")).thenReturn(1.0);
        when(rs.getLong("timeout_seconds")).thenReturn(10L);
        when(rs.getString("status")).thenReturn(status);
        when(rs.getString("stdout")).thenReturn(null);
        when(rs.getString("stderr")).thenReturn(null);
        when(rs.getObject("exit_code", Integer.class)).thenReturn(null);
        when(rs.getObject("duration_ms", Long.class)).thenReturn(null);
        when(rs.getObject("created_at", OffsetDateTime.class)).thenReturn(now);
        when(rs.getObject("updated_at", OffsetDateTime.class)).thenReturn(now);
        when(rs.getObject("finished_at", OffsetDateTime.class)).thenReturn(null);
    }

    @Test
    void getJob_returnsJobWhenFound() throws Exception {
        UUID id = UUID.randomUUID();
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);

        when(mockConn.prepareStatement(anyString())).thenReturn(mockStmt);
        when(mockStmt.executeQuery()).thenReturn(mockRs);
        when(mockRs.next()).thenReturn(true);
        stubJobRow(mockRs, id, "PENDING", now);

        Optional<Job> result = repo.getJob(id, mockConn);

        assertTrue(result.isPresent());
        Job job = result.get();
        assertEquals(id, job.id());
        assertEquals(STATUS.PENDING, job.status());
        assertEquals("print('hi')", job.code());
        assertNull(job.exitCode());
        assertNull(job.finishedAt());
        assertEquals(now.toInstant(), job.createdAt());
        verify(mockStmt).setObject(1, id);
    }

    @Test
    void getJob_returnsEmptyWhenNotFound() throws Exception {
        UUID id = UUID.randomUUID();
        when(mockConn.prepareStatement(anyString())).thenReturn(mockStmt);
        when(mockStmt.executeQuery()).thenReturn(mockRs);
        when(mockRs.next()).thenReturn(false);

        Optional<Job> result = repo.getJob(id, mockConn);

        assertTrue(result.isEmpty());
        verify(mockStmt).setObject(1, id);
    }

    @Test
    void claimNextJob_claimsAndCommitsWhenJobExists() throws Exception {
        UUID id = UUID.randomUUID();
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);

        when(mockConn.getAutoCommit()).thenReturn(true);
        when(mockConn.prepareStatement(anyString())).thenReturn(mockStmt, mockUpdateStmt);
        when(mockStmt.executeQuery()).thenReturn(mockRs);
        when(mockRs.next()).thenReturn(true);
        when(mockRs.getObject(1, UUID.class)).thenReturn(id);

        when(mockUpdateStmt.executeQuery()).thenReturn(mockRs2);
        when(mockRs2.next()).thenReturn(true);
        stubJobRow(mockRs2, id, "RUNNING", now);

        Optional<Job> claimed = repo.claimNextJob(mockConn);

        assertTrue(claimed.isPresent());
        assertEquals(id, claimed.get().id());
        assertEquals(STATUS.RUNNING, claimed.get().status());

        verify(mockConn).setAutoCommit(false);
        verify(mockUpdateStmt).setObject(1, id);
        verify(mockConn).commit();
        verify(mockConn).setAutoCommit(true);
        verify(mockConn, never()).rollback();
    }

    @Test
    void claimNextJob_returnsEmptyWhenQueueIsEmpty() throws Exception {
        when(mockConn.getAutoCommit()).thenReturn(true);
        when(mockConn.prepareStatement(anyString())).thenReturn(mockStmt);
        when(mockStmt.executeQuery()).thenReturn(mockRs);
        when(mockRs.next()).thenReturn(false);

        Optional<Job> claimed = repo.claimNextJob(mockConn);

        assertTrue(claimed.isEmpty());
        verify(mockConn).setAutoCommit(false);
        verify(mockConn).commit();
        verify(mockConn).setAutoCommit(true);
    }

    @Test
    void claimNextJob_rollsBackOnSqlException() throws Exception {
        when(mockConn.getAutoCommit()).thenReturn(true);
        when(mockConn.prepareStatement(anyString())).thenReturn(mockStmt);
        when(mockStmt.executeQuery()).thenThrow(new SQLException("DB error"));

        assertThrows(SQLException.class, () -> repo.claimNextJob(mockConn));

        verify(mockConn).setAutoCommit(false);
        verify(mockConn).rollback();
        verify(mockConn).setAutoCommit(true);
    }

    @Test
    void completeJob_updatesAllResultColumns() throws Exception {
        UUID id = UUID.randomUUID();
        ExecutionResult result = new ExecutionResult(
                0,
                "hello\n",
                "",
                false,
                142L,
                STATUS.COMPLETED
        );

        when(mockConn.prepareStatement(anyString())).thenReturn(mockStmt);
        when(mockStmt.executeUpdate()).thenReturn(1);

        repo.completeJob(id, result, mockConn);

        verify(mockStmt).setObject(1, "COMPLETED", Types.OTHER);
        verify(mockStmt).setString(2, "hello\n");
        verify(mockStmt).setString(3, "");
        verify(mockStmt).setInt(4, 0);
        verify(mockStmt).setLong(5, 142L);
        verify(mockStmt).setObject(6, id);
        verify(mockStmt).executeUpdate();
    }
}