package com.iiooiio.facebookapi.passwordreset.service;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.stereotype.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.Bucket;
import io.github.bucket4j.ConsumptionProbe;
import io.github.bucket4j.Refill;

import com.iiooiio.facebookapi.passwordreset.config.Bucket4jProperties;
import com.iiooiio.facebookapi.passwordreset.exception.RateLimitExceededException;

@Component
public class RateLimiterService {

    private static final Logger log = LoggerFactory.getLogger(RateLimiterService.class);

    private final Map<String, Bucket> buckets = new ConcurrentHashMap<>();
    private final Bucket4jProperties props;

    public RateLimiterService(Bucket4jProperties props) {
        this.props = props;
    }

    public void checkResetRequest(String ip, String email) {
        consume("req:ip:" + ip, props.getResetRequest().getIp().getCapacity(), props.getResetRequest().getIp().getPeriodMinutes());
        consume("req:email:" + normalize(email), props.getResetRequest().getEmail().getCapacity(), props.getResetRequest().getEmail().getPeriodMinutes());
    }

    public void checkResetConfirm(String ip) {
        consume("confirm:ip:" + ip, props.getReset().getIp().getCapacity(), props.getReset().getIp().getPeriodMinutes());
    }

    private void consume(String key, int capacity, int periodMinutes) {
        Bucket bucket = buckets.computeIfAbsent(key, k -> Bucket.builder()
                .addLimit(Bandwidth.classic(capacity, Refill.greedy(capacity, Duration.ofMinutes(periodMinutes))))
                .build());
        ConsumptionProbe probe = bucket.tryConsumeAndReturnRemaining(1);
        if (!probe.isConsumed()) {
            long retryAfterSeconds = Math.max(1, probe.getNanosToWaitForRefill() / 1_000_000_000L);
            throw new RateLimitExceededException(retryAfterSeconds);
        }
    }

    private String normalize(String email) {
        return email == null ? "" : email.trim().toLowerCase();
    }
}
