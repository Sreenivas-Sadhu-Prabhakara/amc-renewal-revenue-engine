package openmsme.amc.domain;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;

/**
 * A renewal nudge that this tool <strong>prepares and never sends</strong>. It
 * writes the message, builds a {@code wa.me} or {@code sms:} link, and waits:
 * the operator taps the link on their own device, in their own WhatsApp or
 * messaging app, and then comes back and confirms it went. Until they do, the
 * nudge reads "prepared" — the tool never shows as sent what it did not send,
 * and it makes no outbound call of any kind.
 *
 * @param seq             1-based within one contract
 * @param window          the renewal window that triggered it, in days before expiry
 * @param preparedAt      when the text was prepared (machine clock)
 * @param channel         WhatsApp or SMS
 * @param text            the message, frozen at preparation so what was sent is known
 * @param sentConfirmedAt when the operator confirmed they sent it, or null
 */
public record Nudge(int seq, int window, Instant preparedAt, Channel channel, String text,
                    Instant sentConfirmedAt) {

    public enum Channel {
        WHATSAPP("WhatsApp"),
        SMS("SMS");

        private final String label;

        Channel(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }

        public static Channel parse(String s) {
            String t = s == null ? "" : s.strip().toUpperCase();
            if (t.equals("WHATSAPP") || t.equals("WA")) {
                return WHATSAPP;
            }
            if (t.equals("SMS")) {
                return SMS;
            }
            throw new IllegalArgumentException("channel must be WHATSAPP or SMS, not \"" + s + "\"");
        }
    }

    public Nudge {
        if (seq < 1) {
            throw new IllegalArgumentException("a nudge needs a sequence number");
        }
        if (preparedAt == null) {
            throw new IllegalArgumentException("a nudge needs the time it was prepared");
        }
        if (channel == null) {
            throw new IllegalArgumentException("a nudge needs a channel");
        }
        if (text == null || text.isBlank()) {
            throw new IllegalArgumentException("a nudge needs its message text");
        }
    }

    /** Never "sent" — only the operator can say that, with {@link #confirmSent}. */
    public String state() {
        return sentConfirmedAt == null ? "prepared, not sent" : "sent, confirmed by the operator";
    }

    public boolean sent() {
        return sentConfirmedAt != null;
    }

    public Nudge confirmSent(Instant at) {
        if (sentConfirmedAt != null) {
            throw new IllegalStateException("nudge " + seq + " is already marked sent");
        }
        if (at == null) {
            throw new IllegalArgumentException("marking a nudge sent needs the time");
        }
        return new Nudge(seq, window, preparedAt, channel, text, at);
    }

    /**
     * The link the operator taps. Nothing here is fetched by the tool: it is
     * printed in the page as an anchor for a human to click.
     *
     * @param phone the customer's number as the operator typed it
     */
    public String link(String phone) {
        String digits = digits(phone);
        String body = URLEncoder.encode(text, StandardCharsets.UTF_8).replace("+", "%20");
        if (channel == Channel.WHATSAPP) {
            return digits.isEmpty() ? "" : "https://wa.me/" + digits + "?text=" + body;
        }
        return "sms:" + digits + "?&body=" + body;
    }

    /** Digits only, so a number typed as "+91 98xxx-xxxxx" still makes a usable link. */
    public static String digits(String phone) {
        StringBuilder b = new StringBuilder();
        for (char c : (phone == null ? "" : phone).toCharArray()) {
            if (c >= '0' && c <= '9') {
                b.append(c);
            }
        }
        return b.toString();
    }

    /**
     * The message. It states the delivery position, including a shortfall,
     * because a renewal ask that implies the service was fully delivered when
     * it was not is the defect this tool is meant to prevent.
     */
    public static String compose(Contract c, Delivery d, long daysToExpiry, String firmName) {
        StringBuilder b = new StringBuilder();
        b.append("Hello ").append(c.customerName().isEmpty() ? "there" : c.customerName()).append(",\n\n");
        b.append("Your AMC for ").append(c.assetDescription());
        if (!c.site().isEmpty()) {
            b.append(" at ").append(c.site());
        }
        b.append(" expires on ").append(c.endOfCover()).append(" — ");
        if (daysToExpiry < 0) {
            b.append("that was ").append(-daysToExpiry).append(" day(s) ago.\n\n");
        } else if (daysToExpiry == 0) {
            b.append("today.\n\n");
        } else {
            b.append("in ").append(daysToExpiry).append(" day(s).\n\n");
        }
        b.append("Service on this contract so far: ").append(d.headline()).append(".\n");
        if (d.hasShortfall()) {
            b.append("We are short by ").append(d.shortfall()).append(" visit(s)");
            if (d.notRecorded() > 0) {
                b.append(" (").append(d.notRecorded()).append(" with nothing recorded at our end)");
            }
            b.append(". We will make these good before renewal or adjust ")
                    .append(d.shortfallValue().toString()).append(" against the renewal.\n");
        }
        b.append("\nMay we renew on the same ").append(c.plan().cadence()).append("?\n");
        if (!firmName.isBlank()) {
            b.append("\n— ").append(firmName.strip());
        }
        return b.toString();
    }
}
