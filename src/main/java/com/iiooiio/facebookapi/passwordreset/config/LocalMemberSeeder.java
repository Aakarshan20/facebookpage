package com.iiooiio.facebookapi.passwordreset.config;

import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.CommandLineRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import com.iiooiio.facebookapi.passwordreset.domain.Member;
import com.iiooiio.facebookapi.passwordreset.repository.MemberRepository;

/**
 * 僅 local profile：建立測試會員（不存在才建立），email 由環境變數讀取。
 * 不做 dev-seed 端點、不用 data.sql。
 */
@Component
@Profile("local")
public class LocalMemberSeeder implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(LocalMemberSeeder.class);

    private final MemberRepository memberRepository;
    private final PasswordEncoder passwordEncoder;

    public LocalMemberSeeder(MemberRepository memberRepository, PasswordEncoder passwordEncoder) {
        this.memberRepository = memberRepository;
        this.passwordEncoder = passwordEncoder;
    }

    @Override
    public void run(String... args) {
        String email = System.getenv("LOCAL_TEST_MEMBER_EMAIL");
        String password = System.getenv("LOCAL_TEST_MEMBER_PASSWORD");
        if (email == null || email.trim().isEmpty() || password == null || password.trim().isEmpty()) {
            log.info("LOCAL_TEST_MEMBER_EMAIL / LOCAL_TEST_MEMBER_PASSWORD 未設定，略過測試會員建立");
            return;
        }
        email = email.trim().toLowerCase();
        Optional<Member> existing = memberRepository.findByEmail(email);
        if (existing.isPresent()) {
            log.info("測試會員已存在 [{}]，略過建立", mask(email));
            return;
        }
        Member member = new Member(email, passwordEncoder.encode(password), "tester");
        memberRepository.save(member);
        log.info("local profile 建立測試會員 [{}]", mask(email));
    }

    private String mask(String email) {
        if (email == null || !email.contains("@")) {
            return "unknown";
        }
        return email.substring(0, email.indexOf('@')) + "***";
    }
}
