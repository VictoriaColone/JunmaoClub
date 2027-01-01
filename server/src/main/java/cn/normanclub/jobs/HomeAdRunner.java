package cn.normanclub.jobs;

import cn.normanclub.business.HomeAdPayments;
import cn.normanclub.business.HomeAdStore;
import cn.normanclub.config.ClubConfig;
import java.time.Clock;
import org.springframework.boot.task.ThreadPoolTaskSchedulerBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.stereotype.Component;

@Component
public class HomeAdRunner {
    private final ClubConfig config;
    private final HomeAdStore db;
    private final HomeAdPayments payments;
    private final Clock clock;
    public HomeAdRunner(ClubConfig config,HomeAdStore db,HomeAdPayments payments,Clock clock){
        this.config=config;this.db=db;this.payments=payments;this.clock=clock;
    }
    @Bean("homeAdScheduler")
    static ThreadPoolTaskScheduler scheduler(ThreadPoolTaskSchedulerBuilder builder){
        return builder.poolSize(1).threadNamePrefix("home-ads-").build();
    }
    @Scheduled(fixedDelay=5000,scheduler="homeAdScheduler")
    public void run(){
        if(config.jobsEnabled)for(String id:db.due(clock.millis()))payments.sync(id);
    }
}
