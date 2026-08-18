package com.banco.account.shared;

/** Raised when a required downstream service cannot be consulted safely. */
public class DependencyUnavailableException extends RuntimeException {
    public DependencyUnavailableException(String dependency, Throwable cause) {
        super("Dependencia no disponible: " + dependency, cause);
    }
}
