package com.iiooiio.facebookapi.passwordreset.service;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.iiooiio.facebookapi.passwordreset.config.AppProperties;
import com.iiooiio.facebookapi.passwordreset.domain.Member;
import com.iiooiio.facebookapi.passwordreset.domain.MemberStatus;
import com.iiooiio.facebookapi.passwordreset.domain.PasswordResetToken;
import com.iiooiio.facebookapi.passwordreset.exception.InvalidTokenException;
import com.iiooiio.facebookapi.passwordreset.exception.PasswordMismatchException;
import com.iiooiio.facebookapi.passwordreset.repository.MemberRepository;
import com.iiooiio.facebookapi.passwordreset.repository.PasswordResetTokenRepository;

@Service
public class PasswordResetServiceImpl implements PasswordResetService {

    private static final Logger log = LoggerFactory.getLogger(PasswordResetServiceImpl.class);

    private final MemberRepository memberRepository;
    private final PasswordResetTokenRepository tokenRepository;
    private final RateLimiterService rateLimiter;
    private final PasswordResetMailSender mailSender;
    private final TokenGenerator tokenGenerator;
    private final PasswordEncoder passwordEncoder;
    private final AppProperties props;

    // 建構子注入（CLAUDE.md：不用 @Autowired 欄位注入）
    public PasswordResetServiceImpl(MemberRepository memberRepository,
                                    PasswordResetTokenRepository tokenRepository,
                                    RateLimiterService rateLimiter,
                                    PasswordResetMailSender mailSender,
                                    TokenGenerator tokenGenerator,
                                    PasswordEncoder passwordEncoder,
                                    AppProperties props) {
        this.memberRepository = memberRepository;
        this.tokenRepository = tokenRepository;
        this.rateLimiter = rateLimiter;
        this.mailSender = mailSender;
        this.tokenGenerator = tokenGenerator;
        this.passwordEncoder = passwordEncoder;
        this.props = props;
    }

    @Override
    @Transactional
    public void requestReset(String email, String clientIp) {
        rateLimiter.checkResetRequest(clientIp, email);

        Optional<Member> found = memberRepository.findByEmail(email);
        if (!found.isPresent() || found.get().getStatus() != MemberStatus.ACTIVE) {
            log.info("password-reset requested for unknown/inactive email [{}]", mask(email));
            return; // 不建 token、不寄信；回應訊息與成功一致（防列舉）
        }
        Member member = found.get();

        // Q-9：舊 token 立即失效
        tokenRepository.invalidateAllByMemberId(member.getId());

        String rawToken = tokenGenerator.generateRawToken();
        String tokenHash = tokenGenerator.sha256Hex(rawToken);
        LocalDateTime expiredAt = LocalDateTime.now(ZoneOffset.UTC)
                .plusMinutes(props.getTokenTtlMinutes());
        tokenRepository.save(new PasswordResetToken(member, tokenHash, expiredAt));

        String link = props.getFrontendBaseUrl().replaceAll("/+$", "")
                + "/reset-password.html?token=" + rawToken;

        // 交易提交後才寄信；寄信交由獨立 bean PasswordResetMailSender 的 @Async 方法非同步執行，
        // 避免回應時間洩漏 email 是否存在；寄信失敗只在該 bean 內記 log（AC-13）
        registerAfterCommit(() -> mailSender.sendResetLink(member.getEmail(), link));
    }

    @Override
    @Transactional
    public void confirmReset(String token, String newPassword, String confirmPassword, String clientIp) {
        rateLimiter.checkResetConfirm(clientIp);

        PasswordResetToken prt = tokenRepository.findByTokenHash(tokenGenerator.sha256Hex(token))
                .orElseThrow(InvalidTokenException::new);
        if (prt.isUsed() || prt.getExpiredAt().isBefore(LocalDateTime.now(ZoneOffset.UTC))) {
            throw new InvalidTokenException();
        }
        if (!newPassword.equals(confirmPassword)) {
            throw new PasswordMismatchException(); // → 400 confirmPassword
        }

        // 在 markUsed 之前先取得會員 ID (此時 session 還在)
        Long memberId = prt.getMember().getId();

        // 一次性使用 + 併發保護：受影響行數 0 代表已被他人使用（AC-15）
        int updated = tokenRepository.markUsed(prt.getId());
        if (updated == 0) {
            throw new InvalidTokenException();
        }

        // 重新載入會員再更新密碼
        Member member = memberRepository.findById(memberId)
                .orElseThrow(InvalidTokenException::new);
        member.setPasswordHash(passwordEncoder.encode(newPassword));
        memberRepository.save(member);
    }

    private void registerAfterCommit(Runnable runnable) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    runnable.run();
                }
            });
        } else {
            // 無交易情境（例如單元測試）直接執行
            runnable.run();
        }
    }

    private String mask(String email) {
        if (email == null || !email.contains("@")) {
            return "unknown";
        }
        return email.substring(0, email.indexOf('@')) + "***";
    }
}
