package si.mybiz.invoices;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

@Configuration
@EnableScheduling
@ConditionalOnProperty(name="MYBIZ_RECURRING_DRAFTS",havingValue="true",matchIfMissing=true)
class RecurringDraftScheduler {
    private static final Logger LOG=LoggerFactory.getLogger(RecurringDraftScheduler.class);
    private final RecurringDrafts drafts;

    RecurringDraftScheduler(RecurringDrafts drafts){this.drafts=drafts;}

    @Scheduled(initialDelayString="${MYBIZ_RECURRENCE_INITIAL_DELAY_MS:30000}",fixedDelayString="${MYBIZ_RECURRENCE_CHECK_INTERVAL_MS:3600000}")
    void generateDueDrafts(){
        var today=RecurringDrafts.today();
        for(var target:drafts.dueTargets(today)){
            try{drafts.generate(target.org(),target.id(),today,null);}
            catch(RuntimeException e){LOG.warn("Recurring invoice drafts could not be generated for contract {}",target.id(),e);}
        }
    }
}
