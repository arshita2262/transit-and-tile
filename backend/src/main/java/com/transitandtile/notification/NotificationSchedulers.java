package com.transitandtile.notification;

import org.springframework.context.annotation.*;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

@Configuration
class NotificationSchedulers {
    @Bean(name="taskScheduler")
    ThreadPoolTaskScheduler defaultTasks(){return scheduler("transit-guest-verification-");}

    @Bean(name="stayNotificationScheduler")
    ThreadPoolTaskScheduler stayTasks(){return scheduler("transit-stay-notices-");}

    private ThreadPoolTaskScheduler scheduler(String prefix){
        var scheduler=new ThreadPoolTaskScheduler();
        scheduler.setThreadNamePrefix(prefix);
        scheduler.setPoolSize(1);
        scheduler.setRemoveOnCancelPolicy(true);
        return scheduler;
    }
}
