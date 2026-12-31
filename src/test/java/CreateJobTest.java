import com.arnav.model.ExecutionRequest;
import com.arnav.repository.JobRepository;
import org.junit.jupiter.api.Test;



import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Types;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

public class CreateJobTest {

    @Test
    void shouldCreateJobAndReturnUuid() throws Exception {

        Connection mockConn = mock(Connection.class);
        PreparedStatement mockStmt = mock(PreparedStatement.class);
        ResultSet resultSet = mock(ResultSet.class);
        UUID expectedId = UUID.randomUUID();

        when(mockConn.prepareStatement(anyString())).thenReturn(mockStmt);
        when(mockStmt.executeQuery()).thenReturn(resultSet);
        when(resultSet.next()).thenReturn(true);
        when(resultSet.getObject("id", UUID.class)).thenReturn(expectedId);

        JobRepository jobRepository = new JobRepository();

        ExecutionRequest request = new ExecutionRequest(
                "System.out.println(\"Hello, World!\");", // code (String)
                512L,                                     // memoryLimitMb (long)
                1.5,                                      // cpuCores (double)
                30L                                       // timeoutSeconds (long)
        );


        UUID actualId = jobRepository.createJob(request, mockConn);
        assertEquals(expectedId,actualId);
        verify(mockStmt).setObject(eq(1), any(UUID.class));
        verify(mockStmt).setString(2, request.code());
        verify(mockStmt).setLong(3, request.memoryLimitMb());
        verify(mockStmt).setDouble(4, request.cpuCores());
        verify(mockStmt).setLong(5, request.timeoutSeconds());
        verify(mockStmt).setObject(6, "PENDING", Types.OTHER);
    }

}
