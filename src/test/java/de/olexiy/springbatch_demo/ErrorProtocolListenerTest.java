package de.olexiy.springbatch_demo;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class ErrorProtocolListenerTest {

    @Mock
    private JdbcTemplate jdbc;

    private ErrorProtocolListener listener;

    @BeforeEach
    void setUp() {
        listener = new ErrorProtocolListener(jdbc, 42L);
    }

    @Test
    void onSkipInRead_insertsReadPhase() {
        listener.onSkipInRead(new RuntimeException("read error"));

        verify(jdbc).update(
                anyString(),
                eq(42L), isNull(),
                eq("READ"),
                eq("java.lang.RuntimeException"),
                eq("read error"));
    }

    @Test
    void onSkipInProcess_insertsProcessPhase() {
        CustomerSource item = new CustomerSource(
                100L, "C-100", "Jane", "Doe",
                LocalDate.of(1990, 1, 1), (short) 35,
                "jane@test.com", "+491234", "DE");

        listener.onSkipInProcess(item, new RuntimeException("process error"));

        verify(jdbc).update(
                anyString(),
                eq(42L), eq(100L),
                eq("PROCESS"),
                eq("java.lang.RuntimeException"),
                eq("process error"));
    }

    @Test
    void onSkipInWrite_insertsWritePhase() {
        CustomerRating item = new CustomerRating(
                200L, "C-200", "John", "Smith",
                LocalDate.of(1985, 6, 15), (short) 39,
                "john@test.com", "+499876", "AT", (short) 85);

        listener.onSkipInWrite(item, new RuntimeException("write error"));

        verify(jdbc).update(
                anyString(),
                eq(42L), eq(200L),
                eq("WRITE"),
                eq("java.lang.RuntimeException"),
                eq("write error"));
    }

    @Test
    void onSkipInRead_withNullMessage_doesNotThrow() {
        // NullPointerException.getMessage() returns null — must not NPE in listener
        assertDoesNotThrow(() -> listener.onSkipInRead(new NullPointerException()));

        verify(jdbc).update(
                anyString(),
                eq(42L), isNull(),
                eq("READ"),
                eq("java.lang.NullPointerException"),
                eq("NullPointerException")); // fallback: class simple name
    }
}
