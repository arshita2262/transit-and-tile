package com.transitandtile.payment;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.*;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.stereotype.Component;

@Component
class HoldExpiryJob {
    private final CheckoutService checkout;
    private final SandboxPaymentMode mode;
    private final boolean enabled;

    HoldExpiryJob(CheckoutService checkout,SandboxPaymentMode mode,@Value("${transit.payments.worker-enabled:true}") boolean enabled){
        this.checkout=checkout;this.mode=mode;this.enabled=enabled;
    }
    @Scheduled(initialDelay=2500,fixedDelay=3000,scheduler="sandboxPaymentScheduler")
    void run(){
        if(!enabled||!mode.sandbox())return;
        checkout.sweepHolds();
        checkout.reconcileLocalBatch();
    }

    @Configuration
    static class Scheduler {
        @Bean(name="sandboxPaymentScheduler")
        ThreadPoolTaskScheduler sandboxPaymentScheduler(){
            var scheduler=new ThreadPoolTaskScheduler();
            scheduler.setThreadNamePrefix("transit-sandbox-payment-");scheduler.setPoolSize(1);
            scheduler.setRemoveOnCancelPolicy(true);return scheduler;
        }
    }
}
