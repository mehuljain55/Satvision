package com.satvision.locationservice;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

/** Wiring check. The background jobs are off, so no Redis or network is needed. */
@SpringBootTest(properties = {
		"satvision.etl.run-on-startup=false",
		"satvision.positions.enabled=false",
		"satvision.etl.cron=-" })
class LocationserviceApplicationTests {

	@Test
	void contextLoads() {
	}

}
