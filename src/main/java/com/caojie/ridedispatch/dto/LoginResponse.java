package com.caojie.ridedispatch.dto;

import com.caojie.ridedispatch.auth.Role;

public record LoginResponse(String token, Role role, long userId) {}
