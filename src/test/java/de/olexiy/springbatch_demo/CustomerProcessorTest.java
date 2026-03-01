package de.olexiy.springbatch_demo;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import javax.sql.DataSource;
import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.*;

@ExtendWith(MockitoExtension.class)
class CustomerProcessorTest {

    @Mock
    private DataSource sourceDataSource;

    @Mock
    private DataSource targetDataSource;

    private CustomerRatingJobConfig config;

    @BeforeEach
    void setUp() {
        config = new CustomerRatingJobConfig(sourceDataSource, targetDataSource);
    }

    // ── calculateReliability boundary values ──────────────────────────────────

    @Test
    void age0Returns60() {
        assertEquals(60, CustomerRatingJobConfig.calculateReliability((short) 0));
    }

    @Test
    void age25Returns60() {
        assertEquals(60, CustomerRatingJobConfig.calculateReliability((short) 25));
    }

    @Test
    void age26Returns85() {
        assertEquals(85, CustomerRatingJobConfig.calculateReliability((short) 26));
    }

    @Test
    void age40Returns85() {
        assertEquals(85, CustomerRatingJobConfig.calculateReliability((short) 40));
    }

    @Test
    void age41Returns90() {
        assertEquals(90, CustomerRatingJobConfig.calculateReliability((short) 41));
    }

    @Test
    void age60Returns90() {
        assertEquals(90, CustomerRatingJobConfig.calculateReliability((short) 60));
    }

    @Test
    void age61Returns70() {
        assertEquals(70, CustomerRatingJobConfig.calculateReliability((short) 61));
    }

    @Test
    void age127Returns70() {
        assertEquals(70, CustomerRatingJobConfig.calculateReliability((short) 127));
    }

    // ── Processor maps all fields correctly ───────────────────────────────────

    @Test
    void processorCopiesAllFieldsCorrectly() throws Exception {
        CustomerSource source = new CustomerSource(
                42L, "C-0042", "Anna", "Müller",
                LocalDate.of(1985, 3, 15), (short) 39,
                "anna@example.com", "+49151234567", "DE");

        CustomerRating result = config.customerProcessor().process(source);

        assertNotNull(result);
        assertEquals(42L,                         result.migrationId());
        assertEquals("C-0042",                    result.customerNumber());
        assertEquals("Anna",                      result.firstName());
        assertEquals("Müller",                    result.lastName());
        assertEquals(LocalDate.of(1985, 3, 15),   result.dateOfBirth());
        assertEquals((short) 39,                  result.age());
        assertEquals("anna@example.com",          result.email());
        assertEquals("+49151234567",              result.phone());
        assertEquals("DE",                        result.countryCode());
        assertEquals((short) 85,                  result.reliability()); // age=39 → bracket 26-40 → 85
    }
}
