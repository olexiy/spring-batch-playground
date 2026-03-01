package de.olexiy.springbatch_demo;

import java.time.LocalDate;

public record CustomerSource(
        long id,
        String customerNumber,
        String firstName,
        String lastName,
        LocalDate dateOfBirth,
        short age,
        String email,
        String phone,
        String countryCode) {}
