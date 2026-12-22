package com.tabletap.it.support;

import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.tabletap.notification.internal.EmailMessage;
import com.tabletap.notification.internal.EmailSender;

/** Captures emails instead of sending them, so tests can read codes and invitation links. */
public class RecordingEmailSender implements EmailSender {

    private final List<EmailMessage> sent = new CopyOnWriteArrayList<>();

    @Override
    public void send(EmailMessage message) {
        sent.add(message);
    }

    public List<EmailMessage> to(String email) {
        return sent.stream().filter(m -> m.to().equals(email)).toList();
    }

    /** Waits for the n-th email to this address (1-based) and returns it. */
    public EmailMessage awaitEmail(String email, int n) {
        await().atMost(Duration.ofSeconds(10)).until(() -> to(email).size() >= n);
        return to(email).get(n - 1);
    }

    public String awaitOtpCode(String email, int n) {
        return extract(awaitEmail(email, n).body(), "code is (\\d{6})");
    }

    public String awaitInvitationToken(String email, int n) {
        return extract(awaitEmail(email, n).body(), "/invite#([A-Za-z0-9_-]+)");
    }

    private static String extract(String body, String regex) {
        Matcher m = Pattern.compile(regex).matcher(body);
        if (!m.find()) {
            throw new AssertionError("Pattern " + regex + " not found in email");
        }
        return m.group(1);
    }
}
