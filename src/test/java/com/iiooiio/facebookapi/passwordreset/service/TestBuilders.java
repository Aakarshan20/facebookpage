package com.iiooiio.facebookapi.passwordreset.service;

import com.iiooiio.facebookapi.passwordreset.domain.Member;
import com.iiooiio.facebookapi.passwordreset.domain.MemberStatus;
import com.iiooiio.facebookapi.passwordreset.domain.PasswordResetToken;

import java.time.LocalDateTime;
import java.time.ZoneOffset;

public final class TestBuilders {

    private TestBuilders() {
    }

    public static Member activeMember(String email) {
        Member m = new Member(email, "$2a$12$exampleHash...", "tester");
        m.setId(1L);
        return m;
    }

    public static Member lockedMember(String email) {
        Member m = activeMember(email);
        m.setStatus(MemberStatus.LOCKED);
        return m;
    }

    public static PasswordResetToken validToken(Member m, String tokenHash) {
        PasswordResetToken t = new PasswordResetToken(m, tokenHash,
                LocalDateTime.now(ZoneOffset.UTC).plusMinutes(30));
        t.setId(1L);
        return t;
    }

    public static PasswordResetToken usedToken(Member m, String tokenHash) {
        PasswordResetToken t = validToken(m, tokenHash);
        t.setUsed(true);
        return t;
    }

    public static PasswordResetToken expiredToken(Member m, String tokenHash) {
        PasswordResetToken t = new PasswordResetToken(m, tokenHash,
                LocalDateTime.now(ZoneOffset.UTC).minusMinutes(1));
        t.setId(1L);
        return t;
    }
}
