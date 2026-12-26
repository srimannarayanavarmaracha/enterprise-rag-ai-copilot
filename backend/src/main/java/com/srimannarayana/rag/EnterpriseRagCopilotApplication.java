
package com.srimannarayana.rag;

import com.srimannarayana.rag.config.RagLimitsProperties;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration;

@SpringBootApplication(
		exclude = UserDetailsServiceAutoConfiguration.class
)
@EnableConfigurationProperties(RagLimitsProperties.class)
public class EnterpriseRagCopilotApplication {

	public static void main(String[] args) {
		SpringApplication.run(
				EnterpriseRagCopilotApplication.class,
				args
		);
	}
}
