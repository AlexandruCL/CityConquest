package cityconquest.ledger.housekeeping;

import java.time.Instant;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/** The minute schedule, switched off by ledger.housekeeping.enabled=false. HousekeepingJob itself always exists. */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "ledger.housekeeping.enabled", havingValue = "true", matchIfMissing = true)
class HousekeepingSchedule {
    private final HousekeepingJob job;

    HousekeepingSchedule(HousekeepingJob job) {
        this.job = job;
    }

    @Scheduled(cron = "30 * * * * *", zone = "UTC")
    void everyMinute() {
        job.tick(Instant.now());
    }
}
