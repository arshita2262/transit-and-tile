package com.transitandtile.entity;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

@Converter
public class BookedTermsConverter implements AttributeConverter<BookedTerms,String> {
    private static final ObjectMapper JSON = new ObjectMapper();
    @Override
    public String convertToDatabaseColumn(BookedTerms terms) {
        if (terms == null) return null;
        try { return JSON.writeValueAsString(terms); }
        catch (JsonProcessingException error) { throw new IllegalArgumentException("Cannot encode booking terms.", error); }
    }
    @Override
    public BookedTerms convertToEntityAttribute(String value) {
        if (value == null) return null;
        try { return JSON.readValue(value, BookedTerms.class); }
        catch (JsonProcessingException error) { throw new IllegalArgumentException("Invalid historical booking terms.", error); }
    }
}
