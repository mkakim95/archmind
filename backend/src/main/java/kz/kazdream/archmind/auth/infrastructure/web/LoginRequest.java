package kz.kazdream.archmind.auth.infrastructure.web;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Sign-in payload. The bounds keep an oversized body from reaching the
 * credential comparison at all; they are not a password policy, which belongs to
 * whoever configures the deployment.
 */
public record LoginRequest(
        @NotBlank @Size(max = 200) String username,
        @NotBlank @Size(max = 400) String password) {

    /** Keeps the credential out of validation logs and error reports. */
    @Override
    public String toString() {
        return "LoginRequest[username=<redacted>, password=<redacted>]";
    }
}
