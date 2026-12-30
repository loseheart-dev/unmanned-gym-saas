package com.hiking.gymsaas.maintenance.model.dto;

@com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.ALWAYS)
public record Edit(String field, long id, String original, String value) {
    public String key() { return field + ":" + id; }
}
