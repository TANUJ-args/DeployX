package com.deployx.controlplane.service;

import com.deployx.controlplane.dto.BuildJobMessage;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class BuildJobPublisher {

    private final RabbitTemplate rabbitTemplate;
    private final String buildJobsQueueName;

    public BuildJobPublisher(
            RabbitTemplate rabbitTemplate,
            @Value("${deployx.rabbitmq.build-jobs-queue}") String buildJobsQueueName) {
        this.rabbitTemplate = rabbitTemplate;
        this.buildJobsQueueName = buildJobsQueueName;
    }

    public void publish(BuildJobMessage message) {
        rabbitTemplate.convertAndSend("", buildJobsQueueName, message);
    }
}
