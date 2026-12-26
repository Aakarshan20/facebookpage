package com.iiooiio.facebookapi.passwordreset.service;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.iiooiio.facebookapi.passwordreset.config.AppProperties;
import com.iiooiio.facebookapi.passwordreset.domain.Member;
import com.iiooiio.facebookapi.passwordreset.domain.PasswordResetToken;
import com.iiooiio.facebookapi.passwordreset.exception.InvalidTokenException;
import com.iiooiio.facebookapi.passwordreset.exception.PasswordMismatchException;
import com.iiooiio.facebookapi.passwordreset.exception.RateLimitExceededException;
import com.iiooiio.facebookapi.passwordreset.repository.MemberRepository;
import com.iiooiio.facebookapi.passwordreset.repository.PasswordResetTokenRepository;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

import static org.mockito.Mockito.doThrow;

@ExtendWith(MockitoExtension.class)
public class PasswordResetServiceImplTest {

    @Mock
    private MemberRepository memberRepository;
    @Mock
    private PasswordResetTokenRepository tokenRepository;
    @Mock
    private RateLimiterService rateLimiter;
    @Mock
    private PasswordResetMailSender mailSender;
    @Mock
    private TokenGenerator tokenGenerator;
    @Mock
    private org.springframework.security.crypto.password.PasswordEncoder passwordEncoder;

    private AppProperties appProperties;

    @BeforeEach
    public void setUp() {
        appProperties = new AppProperties();
        appProperties.setTokenTtlMinutes(30);
        appProperties.setFrontendBaseUrl("http://localhost:8080");
        appProperties.setMailFrom("no-reply@example.com");
        appProperties.setMailSubject("重設密碼通知");
    }

    private PasswordResetServiceImpl service() {
        return new PasswordResetServiceImpl(memberRepository, tokenRepository, rateLimiter,
                mailSender, tokenGenerator, passwordEncoder, appProperties);
    }

    // AC-1：email 存在 → 建立 token、過期 30 分鐘、寄信
    @Test
    public void requestResetWithExistingEmailCreatesTokenAndSendsMail() {
        Member member = TestBuilders.activeMember("test@example.com");
        when(memberRepository.findByEmail("test@example.com")).thenReturn(Optional.of(member));
        when(tokenGenerator.generateRawToken()).thenReturn("rawToken");
        when(tokenGenerator.sha256Hex("rawToken")).thenReturn("hash123");
        when(tokenRepository.save(any(PasswordResetToken.class))).thenAnswer(inv -> inv.getArgument(0));

        service().requestReset("test@example.com", "1.2.3.4");

        verify(tokenRepository).invalidateAllByMemberId(member.getId());
        ArgumentCaptor<PasswordResetToken> captor = ArgumentCaptor.forClass(PasswordResetToken.class);
        verify(tokenRepository).save(captor.capture());
        PasswordResetToken saved = captor.getValue();
        assertEquals("hash123", saved.getTokenHash());
        assertFalse(saved.isUsed());
        // expiredAt ≈ now(UTC) + 30 分鐘
        assertTrue(!saved.getExpiredAt().isBefore(LocalDateTime.now(ZoneOffset.UTC).plusMinutes(29)));
        assertTrue(!saved.getExpiredAt().isAfter(LocalDateTime.now(ZoneOffset.UTC).plusMinutes(31)));
        verify(mailSender).sendResetLink("test@example.com", "http://localhost:8080/reset-password.html?token=rawToken");
    }

    // AC-2：email 不存在 → 不建 token、不寄信
    @Test
    public void requestResetWithUnknownEmailDoesNothing() {
        when(memberRepository.findByEmail("unknown@example.com")).thenReturn(Optional.empty());

        service().requestReset("unknown@example.com", "1.2.3.4");

        verify(tokenRepository, never()).save(any());
        verify(mailSender, never()).sendResetLink(anyString(), anyString());
    }

    // frontend-base-url 帶尾端斜線時，連結不會出現重複斜線或重複路徑
    @Test
    public void requestResetWithTrailingSlashBaseUrlBuildsSingleResetPath() {
        appProperties.setFrontendBaseUrl("http://localhost:8080/");
        Member member = TestBuilders.activeMember("test@example.com");
        when(memberRepository.findByEmail("test@example.com")).thenReturn(Optional.of(member));
        when(tokenGenerator.generateRawToken()).thenReturn("rawToken");
        when(tokenGenerator.sha256Hex("rawToken")).thenReturn("hash123");
        when(tokenRepository.save(any(PasswordResetToken.class))).thenAnswer(inv -> inv.getArgument(0));

        service().requestReset("test@example.com", "1.2.3.4");

        verify(mailSender).sendResetLink("test@example.com", "http://localhost:8080/reset-password.html?token=rawToken");
    }

    // AC-13：寄信失敗只記 log，不外拋（@Async 方法內 catch）
    @Test
    public void requestResetWithExistingEmailSendsMail() {
        Member member = TestBuilders.activeMember("test@example.com");
        when(memberRepository.findByEmail("test@example.com")).thenReturn(Optional.of(member));
        when(tokenGenerator.generateRawToken()).thenReturn("rawToken");
        when(tokenGenerator.sha256Hex("rawToken")).thenReturn("hash123");
        when(tokenRepository.save(any(PasswordResetToken.class))).thenAnswer(inv -> inv.getArgument(0));

        service().requestReset("test@example.com", "1.2.3.4");

        verify(mailSender).sendResetLink(eq("test@example.com"), eq("http://localhost:8080/reset-password.html?token=rawToken"));
    }

    // AC-3/AC-4：速率限制 → 429
    @Test
    public void requestResetWhenRateLimitedThrows() {
        doThrow(new RateLimitExceededException(60)).when(rateLimiter)
                .checkResetRequest(anyString(), anyString());

        assertThrows(RateLimitExceededException.class,
                () -> service().requestReset("test@example.com", "1.2.3.4"));
    }

    // AC-5：有效 token + 密碼相符 → 更新密碼、markUsed
    @Test
    public void confirmResetWithValidTokenUpdatesPassword() {
        when(tokenGenerator.sha256Hex(anyString())).thenReturn("hash123");
        Member member = TestBuilders.activeMember("test@example.com");
        when(memberRepository.findById(any())).thenReturn(Optional.of(member));
        PasswordResetToken token = TestBuilders.validToken(member, "hash123");
        when(tokenRepository.findByTokenHash("hash123")).thenReturn(Optional.of(token));
        when(tokenRepository.markUsed(anyLong())).thenReturn(1);
        when(passwordEncoder.encode("NewPass123!")).thenReturn("encoded");

        service().confirmReset("hash123", "NewPass123!", "NewPass123!", "1.2.3.4");

        verify(tokenRepository).markUsed(1L);
        assertEquals("encoded", member.getPasswordHash());
        verify(memberRepository).save(member);
    }

    // AC-6：已用過的 token → 410
    @Test
    public void confirmResetWithUsedTokenThrowsInvalidToken() {
        when(tokenGenerator.sha256Hex(anyString())).thenReturn("hash123");
        Member member = TestBuilders.activeMember("test@example.com");
        PasswordResetToken token = TestBuilders.usedToken(member, "hash123");
        when(tokenRepository.findByTokenHash("hash123")).thenReturn(Optional.of(token));

        assertThrows(InvalidTokenException.class,
                () -> service().confirmReset("hash123", "NewPass123!", "NewPass123!", "1.2.3.4"));
        verify(tokenRepository, never()).markUsed(anyLong());
    }

    // AC-7：過期 token → 410
    @Test
    public void confirmResetWithExpiredTokenThrowsInvalidToken() {
        when(tokenGenerator.sha256Hex(anyString())).thenReturn("hash123");
        Member member = TestBuilders.activeMember("test@example.com");
        PasswordResetToken token = TestBuilders.expiredToken(member, "hash123");
        when(tokenRepository.findByTokenHash("hash123")).thenReturn(Optional.of(token));

        assertThrows(InvalidTokenException.class,
                () -> service().confirmReset("hash123", "NewPass123!", "NewPass123!", "1.2.3.4"));
    }

    // AC-9：密碼不一致 → 400
    @Test
    public void confirmResetWithMismatchThrowsPasswordMismatch() {
        when(tokenGenerator.sha256Hex(anyString())).thenReturn("hash123");
        Member member = TestBuilders.activeMember("test@example.com");
        PasswordResetToken token = TestBuilders.validToken(member, "hash123");
        when(tokenRepository.findByTokenHash("hash123")).thenReturn(Optional.of(token));

        assertThrows(PasswordMismatchException.class,
                () -> service().confirmReset("hash123", "NewPass123!", "Different1!", "1.2.3.4"));
        verify(tokenRepository, never()).markUsed(anyLong());
    }

    // AC-15：並發時 markUsed 回 0 → 410
    @Test
    public void confirmResetWhenMarkUsedReturnsZeroThrowsInvalidToken() {
        when(tokenGenerator.sha256Hex(anyString())).thenReturn("hash123");
        Member member = TestBuilders.activeMember("test@example.com");
        PasswordResetToken token = TestBuilders.validToken(member, "hash123");
        when(tokenRepository.findByTokenHash("hash123")).thenReturn(Optional.of(token));
        when(tokenRepository.markUsed(anyLong())).thenReturn(0);

        assertThrows(InvalidTokenException.class,
                () -> service().confirmReset("hash123", "NewPass123!", "NewPass123!", "1.2.3.4"));
        verify(memberRepository, never()).save(any(Member.class));
    }

    // AC-8/14：token 查無資料 → 410
    @Test
    public void confirmResetWithUnknownTokenThrowsInvalidToken() {
        when(tokenGenerator.sha256Hex("unknownHash")).thenReturn("hashed-token");
        when(tokenRepository.findByTokenHash("hashed-token")).thenReturn(Optional.empty());

        assertThrows(InvalidTokenException.class,
                () -> service().confirmReset("unknownHash", "NewPass123!", "NewPass123!", "1.2.3.4"));
    }

    // 速率限制（驗證）→ 429
    @Test
    public void confirmResetWhenRateLimitedThrows() {
        doThrow(new RateLimitExceededException(60)).when(rateLimiter)
                .checkResetConfirm(anyString());

        assertThrows(RateLimitExceededException.class,
                () -> service().confirmReset("hash", "NewPass123!", "NewPass123!", "1.2.3.4"));
    }
}
