
package com.webvideoplayer.player;

import com.webvideoplayer.player.backup.RestoreApplier;
import com.webvideoplayer.player.config.PersonProfileStorageProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
@EnableConfigurationProperties(PersonProfileStorageProperties.class)
public class CineBoxApplication {

	public static void main(String[] args) {
		SpringApplication application = new SpringApplication(CineBoxApplication.class);
		// Added here, not in META-INF/spring.factories: the installer packages only the classes.
		application.addListeners(new RestoreApplier());
		application.run(args);
	}
}
