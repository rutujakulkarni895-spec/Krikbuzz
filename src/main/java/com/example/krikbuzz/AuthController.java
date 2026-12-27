package com.example.krikbuzz;

import java.util.Map;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/auth")
public class AuthController {
	private final JdbcTemplate jdbc;
	private final PasswordEncoder passwordEncoder;
	private final JwtService jwtService;

	public AuthController(JdbcTemplate jdbc, PasswordEncoder passwordEncoder, JwtService jwtService) {
		this.jdbc = jdbc;
		this.passwordEncoder = passwordEncoder;
		this.jwtService = jwtService;
	}

	@PostMapping("/signup")
	public Map<String, Object> signup(@Valid @RequestBody SignupRequest request) {
		try {
			Long id = jdbc.queryForObject("""
					INSERT INTO users (email, password_hash, name, role) VALUES (?, ?, ?, 'FAN')
					RETURNING id
					""", Long.class, request.email().trim().toLowerCase(), passwordEncoder.encode(request.password()), request.name().trim());
			return loginResponse(id, request.email().trim().toLowerCase(), request.name().trim(), "FAN");
		} catch (DuplicateKeyException exception) {
			throw new ResponseStatusException(HttpStatus.CONFLICT, "An account with that email already exists");
		}
	}

	@PostMapping("/login")
	public Map<String, Object> login(@Valid @RequestBody LoginRequest request) {
		return jdbc.query("""
				SELECT id, email, password_hash, name, role FROM users WHERE email = ?
				""", rs -> {
			if (!rs.next() || !passwordEncoder.matches(request.password(), rs.getString("password_hash"))) {
				throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid email or password");
			}
			return loginResponse(rs.getLong("id"), rs.getString("email"), rs.getString("name"), rs.getString("role"));
		}, request.email().trim().toLowerCase());
	}

	private Map<String, Object> loginResponse(long id, String email, String name, String role) {
		return Map.of(
				"token", jwtService.create(id, email, role),
				"user", Map.of("id", id, "email", email, "name", name, "role", role));
	}

	public record SignupRequest(
			@NotBlank @Email @Size(max = 320) String email,
			@NotBlank @Size(min = 8, max = 72) String password,
			@NotBlank @Size(max = 120) String name) {}

	public record LoginRequest(@NotBlank @Email String email, @NotBlank String password) {}
}
