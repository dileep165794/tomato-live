package com.tomatolive.auth;

import java.util.UUID;

public record AuthUser(UUID id, Role role) {
    public boolean isAdmin() { return role == Role.ADMIN; }
    public boolean is(Role expected, UUID ownerId) { return role == expected && id.equals(ownerId); }
}
