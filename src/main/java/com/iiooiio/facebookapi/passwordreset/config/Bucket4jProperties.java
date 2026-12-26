package com.iiooiio.facebookapi.passwordreset.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app.rate-limit")
public class Bucket4jProperties {

    private ResetRequest resetRequest = new ResetRequest();
    private Reset reset = new Reset();

    public ResetRequest getResetRequest() {
        return resetRequest;
    }

    public void setResetRequest(ResetRequest resetRequest) {
        this.resetRequest = resetRequest;
    }

    public Reset getReset() {
        return reset;
    }

    public void setReset(Reset reset) {
        this.reset = reset;
    }

    public static class ResetRequest {

        private Limit ip = new Limit();
        private Limit email = new Limit();

        public Limit getIp() {
            return ip;
        }

        public void setIp(Limit ip) {
            this.ip = ip;
        }

        public Limit getEmail() {
            return email;
        }

        public void setEmail(Limit email) {
            this.email = email;
        }
    }

    public static class Reset {

        private Limit ip = new Limit();

        public Limit getIp() {
            return ip;
        }

        public void setIp(Limit ip) {
            this.ip = ip;
        }
    }

    public static class Limit {

        private int capacity = 5;
        private int periodMinutes = 15;

        public int getCapacity() {
            return capacity;
        }

        public void setCapacity(int capacity) {
            this.capacity = capacity;
        }

        public int getPeriodMinutes() {
            return periodMinutes;
        }

        public void setPeriodMinutes(int periodMinutes) {
            this.periodMinutes = periodMinutes;
        }
    }
}
