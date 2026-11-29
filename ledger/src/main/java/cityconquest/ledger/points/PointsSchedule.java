package cityconquest.ledger.points;

import java.time.Instant;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/** The minute schedule, switched off by ledger.points.enabled=false. PointsJob itself always exists. */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "ledger.points.enabled", havingValue = "true", matchIfMissing = true)
class PointsSchedule {
    private final PointsJob job;

    PointsSchedule(PointsJob job) {
        this.job = job;
    }

    @Scheduled(cron = "1 * * * * *", zone = "UTC")
    void everyMinute() {
        job.tick(Instant.now());
    }
}
