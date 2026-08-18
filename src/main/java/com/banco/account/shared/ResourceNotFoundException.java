package com.banco.account.shared;

import lombok.Getter;

/** Recurso inexistente. Se traduce en HTTP 404 con código BNK-2000. */
@Getter
public class ResourceNotFoundException extends RuntimeException {

    private final String resource;
    private final String identifier;

    public ResourceNotFoundException(String resource, String identifier) {
        super("%s no encontrado: %s".formatted(resource, identifier));
        this.resource = resource;
        this.identifier = identifier;
    }

    public ResourceNotFoundException(String message) {
        super(message);
        this.resource = null;
        this.identifier = null;
    }
}
