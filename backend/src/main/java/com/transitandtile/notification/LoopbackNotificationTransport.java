package com.transitandtile.notification;

import jakarta.mail.*;
import jakarta.mail.internet.*;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Properties;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.*;
import org.springframework.stereotype.Component;

/** Phase 7 deliberately has no live provider. Only synthetic .test destinations and numeric loopback are routable. */
@Component
class LoopbackNotificationTransport implements NotificationWorker.Transport {
    private final boolean available;
    private final int port;
    LoopbackNotificationTransport(Environment env,@Value("${transit.notify-loopback-enabled:false}") boolean enabled,
                                  @Value("${transit.notify-loopback-port:14025}") int port){
        if(port<1024||port>65535)throw new IllegalArgumentException("Expected a high local SMTP fixture port.");
        this.port=port;
        this.available=enabled&&env.acceptsProfiles(Profiles.of("local"));
    }
    boolean available(){return available;}

    @Override public NotificationWorker.Receipt send(NotificationWorker.Message outgoing){
        if(!available||!NotificationEvents.synthetic(outgoing.recipient()))
            return new NotificationWorker.Receipt(NotificationWorker.Delivery.PERMANENT,null);
        Properties config=new Properties();
        config.setProperty("mail.smtp.host","127.0.0.1");config.setProperty("mail.smtp.port",Integer.toString(port));
        config.setProperty("mail.smtp.auth","false");config.setProperty("mail.smtp.localhost","localhost");
        config.setProperty("mail.smtp.connectiontimeout","1500");config.setProperty("mail.smtp.timeout","1500");
        config.setProperty("mail.smtp.writetimeout","1500");
        Session session=Session.getInstance(config);
        MimeMessage message;
        try{
            message=new MimeMessage(session);
            message.setFrom(new InternetAddress("stay-updates@transitandtile.test"));
            message.setRecipient(Message.RecipientType.TO,new InternetAddress(outgoing.recipient(),true));
            message.setSubject(outgoing.subject(),StandardCharsets.UTF_8.name());
            message.setText(outgoing.text(),StandardCharsets.UTF_8.name());
            message.saveChanges();
            message.setHeader("Message-ID",outgoing.stableReference());
        }catch(MessagingException rejected){
            return new NotificationWorker.Receipt(NotificationWorker.Delivery.PERMANENT,null);
        }
        Transport smtp=null;
        try{
            smtp=session.getTransport("smtp");
            try { smtp.connect("127.0.0.1",port,null,null); }
            catch(MessagingException notConnected){return new NotificationWorker.Receipt(NotificationWorker.Delivery.RETRYABLE,null);}
            try{
                smtp.sendMessage(message,message.getAllRecipients());
                return new NotificationWorker.Receipt(NotificationWorker.Delivery.ACCEPTED,outgoing.stableReference());
            }catch(jakarta.mail.SendFailedException response){
                var failed=response.getInvalidAddresses();
                if(failed!=null&&failed.length>0){
                    String detail=java.util.Objects.toString(response.getMessage(),"").toLowerCase(Locale.ROOT);
                    if(detail.matches("(?s).*\\b5[0-9]{2}\\b.*"))return new NotificationWorker.Receipt(NotificationWorker.Delivery.PERMANENT,null);
                }
                return new NotificationWorker.Receipt(NotificationWorker.Delivery.UNCERTAIN,null);
            }catch(MessagingException unclear){
                return new NotificationWorker.Receipt(NotificationWorker.Delivery.UNCERTAIN,null);
            }
        }catch(MessagingException unavailable){
            return new NotificationWorker.Receipt(NotificationWorker.Delivery.RETRYABLE,null);
        }finally{
            if(smtp!=null)try{smtp.close();}catch(MessagingException ignored){/* An acknowledgement already received is still valid. */}
        }
    }
}
