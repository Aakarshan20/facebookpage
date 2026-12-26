package com.iiooiio.facebookapi.passwordreset.service;

import com.iiooiio.facebookapi.passwordreset.exception.InvalidTokenException;
import com.iiooiio.facebookapi.passwordreset.exception.PasswordMismatchException;
import com.iiooiio.facebookapi.passwordreset.exception.RateLimitExceededException;

public interface PasswordResetService {

    /**
     * 申請重設密碼。
     * 不論 email 是否存在都正常返回（防列舉）；僅在 email 存在且狀態為 ACTIVE 時建立 token 並寄信。
     * 舊的未使用 token 會立即失效（used=true）。
     *
     * @param email    會員輸入的 email（已通過格式驗證）
     * @param clientIp 來源 IP（用於速率限制）
     * @throws RateLimitExceededException 超出速率限制
     */
    void requestReset(String email, String clientIp);

    /**
     * 以 token 執行密碼重設。
     * 驗證 token 存在、未過期、未使用；成功後更新 password_hash 並將 token 標記為已用。
     *
     * @param token           信中連結帶的明文 token
     * @param newPassword     新密碼
     * @param confirmPassword 確認密碼（需與 newPassword 相同）
     * @param clientIp        來源 IP（用於速率限制）
     * @throws InvalidTokenException      token 無效/過期/已用
     * @throws PasswordMismatchException  兩次密碼不一致
     * @throws RateLimitExceededException 超出速率限制
     */
    void confirmReset(String token, String newPassword, String confirmPassword, String clientIp);
}
