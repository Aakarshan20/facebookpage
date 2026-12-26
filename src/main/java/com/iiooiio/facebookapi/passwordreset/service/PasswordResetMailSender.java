package com.iiooiio.facebookapi.passwordreset.service;

import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;

import com.iiooiio.facebookapi.passwordreset.config.AppProperties;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Component
public class PasswordResetMailSender {

    private static final Logger log = LoggerFactory.getLogger(PasswordResetMailSender.class);

    private final JavaMailSender mailSender;
    private final AppProperties props;

    public PasswordResetMailSender(JavaMailSender mailSender, AppProperties props) {
        this.mailSender = mailSender;
        this.props = props;
    }

    @Async
    public void sendResetLink(String to, String resetLink) {
        try {
            SimpleMailMessage msg = new SimpleMailMessage();
            msg.setFrom(props.getMailFrom());
            msg.setTo(to);
            msg.setSubject(props.getMailSubject());
            msg.setText("請於 30 分鐘內點擊以下連結重設密碼：\n" + resetLink);
            mailSender.send(msg);
        } catch (Exception e) {
            // 僅記 log（遮罩 to），不外拋——不影響 API 回應（AC-13）
            log.error("send reset mail failed (masked to={})", mask(to), e);
        }
    }

    private String mask(String email) {
        if (email == null || !email.contains("@")) {
            return "unknown";
        }
        return email.substring(0, email.indexOf('@')) + "***";
    }
}
