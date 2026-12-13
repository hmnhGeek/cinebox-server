package com.webvideoplayer.player;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.nio.file.Files;
import java.nio.file.Path;

@SpringBootTest
class PlayerApplicationTests {

	private static final Path DIR;

	static {
		try {
			DIR = Files.createTempDirectory("cinebox-context-test");
		} catch (Exception ex) {
			throw new ExceptionInInitializerError(ex);
		}
	}

	// Never touch the developer's real database or keys from tests.
	@DynamicPropertySource
	static void isolatedStorage(DynamicPropertyRegistry registry) {
		registry.add("cinebox.database.path", () -> DIR.resolve("test.db").toString());
		registry.add("cinebox.database.key-file", () -> DIR.resolve("db.key").toString());
		registry.add("cinebox.person-profiles.storage.root", () -> DIR.resolve("profiles").toString());
		registry.add("cinebox.person-profiles.storage.key-file", () -> DIR.resolve("img.key").toString());
	}

	@Test
	void contextLoads() {
	}

}
