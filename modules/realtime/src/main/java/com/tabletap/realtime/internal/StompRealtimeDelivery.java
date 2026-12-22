package com.tabletap.realtime.internal;

import java.nio.charset.StandardCharsets;

import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.stereotype.Component;
import org.springframework.util.MimeTypeUtils;

import com.tabletap.common.realtime.LocalRealtimeDelivery;
import com.tabletap.common.realtime.RealtimeMessage;

import tools.jackson.databind.json.JsonMapper;

/** Hands a message to this instance's STOMP subscribers, as JSON. */
@Component
class StompRealtimeDelivery implements LocalRealtimeDelivery {

    private final SimpMessagingTemplate template;
    private final JsonMapper json;

    StompRealtimeDelivery(SimpMessagingTemplate template, JsonMapper json) {
        this.template = template;
        this.json = json;
    }

    @Override
    public void deliver(RealtimeMessage message) {
        SimpMessageHeaderAccessor headers = SimpMessageHeaderAccessor.create(SimpMessageType.MESSAGE);
        headers.setContentType(MimeTypeUtils.APPLICATION_JSON);
        headers.setLeaveMutable(true);
        byte[] body = json.writeValueAsString(message.payload()).getBytes(StandardCharsets.UTF_8);
        template.send(message.topic().destination(), MessageBuilder.createMessage(body, headers.getMessageHeaders()));
    }
}
