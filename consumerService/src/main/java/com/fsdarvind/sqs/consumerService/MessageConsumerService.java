package com.fsdarvind.sqs.consumerService;

import io.awspring.cloud.sqs.annotation.SqsListener;
import org.springframework.stereotype.Service;

@Service
public class MessageConsumerService {

    // @SqsListener tells Spring: "keep polling this queue in the background"
    // The moment a message arrives, Spring calls this method automatically
    // You don't need to write any polling loop — the library handles it
    @SqsListener("${app.queues.main}")
    public void consumeFromMainQueue(String message) {

        // For now we just log it — in real life you'd process it here
        // (save to DB, call another service, etc.)
        System.out.println("=== [MAIN QUEUE] Message received ===");
        System.out.println("Content: " + message);
        System.out.println("=====================================");

        // After this method returns without throwing an exception,
        // Spring Cloud AWS automatically deletes the message from SQS
        // (this is called "acknowledging" the message)
    }

    // This listener watches the DLQ separately
    // In production you'd alert/notify someone when messages land here
    // because it means something failed processing multiple times
    @SqsListener("${app.queues.dlq}")
    public void consumeFromDlq(String message) {

        // We're logging it differently so you can clearly see in console
        // which queue the message came from
        System.out.println("!!! [DLQ] Dead-letter message received !!!");
        System.out.println("Content: " + message);
        System.out.println("Action needed: investigate why this message failed");
        System.out.println("!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!");
    }
}