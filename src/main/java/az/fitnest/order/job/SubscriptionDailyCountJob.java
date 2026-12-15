package az.fitnest.order.job;

import az.fitnest.order.repository.SubscriptionDailyCountRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.ZoneId;

/** Hourly, so a restart never costs a whole day; runs after the :00 expiry job. */
@Component
@RequiredArgsConstructor
@Slf4j
public class SubscriptionDailyCountJob {

    private final SubscriptionDailyCountRepository repository;

    @EventListener(ApplicationReadyEvent.class)
    @Scheduled(cron = "0 5 * * * *")
    public void recordToday() {
        try {
            repository.record(LocalDate.now(ZoneId.of("Asia/Baku")));
        } catch (Exception e) {
            log.warn("Daily subscription counts were not recorded: {}", e.getMessage());
        }
    }
}
