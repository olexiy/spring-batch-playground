package de.olexiy.springbatch_demo;

import java.time.LocalDate;

public record CustomerRating(
        long migrationId,
        String customerNumber,
        String firstName,
        String lastName,
        LocalDate dateOfBirth,
        short age,
        String email,
        String phone,
        String countryCode,
        short reliability) {}
