package edu.campus.activity.security;

import edu.campus.activity.model.Role;

public record AuthenticatedUser(
        Long userId,
        String username,
        String fullName,
        Role role,
        String clientIp
) {}
