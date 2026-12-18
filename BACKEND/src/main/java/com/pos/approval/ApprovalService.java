package com.pos.approval;

import org.springframework.beans.factory.annotation.Autowired;
import com.pos.audit.AuditService;
import com.pos.audit.AuditAction;
import com.pos.auth.LoginAttemptService;
import com.pos.common.BusinessException;
import com.pos.user.Role;
import com.pos.user.User;
import com.pos.user.UserRepository;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Duyệt tại quầy bằng PIN của quản lý (dùng cho thu ngân hoàn trả hàng).
 * Quản lý nhập tài khoản + PIN ngay trên máy POS; server cấp một mã duyệt dùng một lần,
 * gắn với thu ngân, chi nhánh và số tiền tối đa được duyệt, hết hạn sau vài phút.
 */
@Service
public class ApprovalService {

    private static final Duration GRANT_TTL = Duration.ofMinutes(5);

    /** Việc cần quản lý duyệt */
    public enum Purpose {
        REFUND("hoàn trả");

        final String label;

        Purpose(String label) {
            this.label = label;
        }
    }

    /** Một lần duyệt chưa dùng */
    record Grant(Purpose purpose, Long approverId, Long requesterId, Long branchId, BigDecimal maxAmount, Instant expiresAt) {}

    private final Map<String, Grant> grants = new ConcurrentHashMap<>();
    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final LoginAttemptService loginAttemptService;

    /** Nhật ký thao tác; để trống trong unit test dựng service bằng tay */
    @Autowired(required = false)
    private AuditService auditService;

    public ApprovalService(UserRepository userRepository, PasswordEncoder passwordEncoder,
                           LoginAttemptService loginAttemptService) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.loginAttemptService = loginAttemptService;
    }

    /** Quản lý tự đặt hoặc đổi PIN, phải nhập lại mật khẩu đăng nhập */
    @Transactional
    public void setPin(User actor, String currentPassword, String pin) {
        if (!isApprover(actor)) {
            throw new BusinessException("APPROVAL_FORBIDDEN", "Chỉ quản lý hoặc quản trị được đặt PIN duyệt", HttpStatus.FORBIDDEN);
        }
        if (currentPassword == null || !passwordEncoder.matches(currentPassword, actor.getPassword())) {
            throw new BusinessException("AUTH_INVALID_CREDENTIALS", "Mật khẩu hiện tại không đúng", HttpStatus.UNAUTHORIZED);
        }
        if (pin == null || !pin.matches("\\d{4,6}")) {
            throw new BusinessException("INVALID_PIN", "PIN phải gồm 4 đến 6 chữ số");
        }
        User user = userRepository.findById(actor.getId()).orElseThrow();
        user.setApprovalPinHash(passwordEncoder.encode(pin));
        userRepository.save(user);
    }

    public boolean hasPin(User user) {
        return user.getApprovalPinHash() != null;
    }

    /**
     * Quản lý nhập PIN duyệt cho thu ngân hoàn trả tối đa amount.
     * Sai PIN nhiều lần thì khóa như đăng nhập sai (khóa theo tài khoản quản lý).
     */
    public GrantResult approveRefund(User requester, String approverUsername, String pin, BigDecimal amount) {
        return approve(Purpose.REFUND, requester, approverUsername, pin, amount);
    }

    private GrantResult approve(Purpose purpose, User requester, String approverUsername, String pin, BigDecimal amount) {
        if (approverUsername == null || approverUsername.isBlank() || pin == null || amount == null
                || amount.compareTo(BigDecimal.ZERO) <= 0) {
            throw new BusinessException("INVALID_APPROVAL_REQUEST", "Thiếu tài khoản quản lý, PIN hoặc số tiền cần duyệt");
        }
        String lockKey = "pin:" + approverUsername;
        loginAttemptService.checkNotLocked(lockKey);

        User approver = userRepository.findByUsername(approverUsername.trim()).orElse(null);
        boolean valid = approver != null && Boolean.TRUE.equals(approver.getActive()) && isApprover(approver)
                && approver.getApprovalPinHash() != null
                && passwordEncoder.matches(pin, approver.getApprovalPinHash());
        if (!valid) {
            loginAttemptService.recordFailure(lockKey);
            if (auditService != null) {
                auditService.logIndependent(AuditAction.DISCOUNT_PIN_FAILED, "USER", approver != null ? approver.getId() : null,
                        requester.getCurrentBranchId(), "Sai PIN duyệt " + purpose.label + ", tài khoản quản lý: " + approverUsername.trim(), null);
            }
            throw new BusinessException("APPROVAL_PIN_INVALID",
                    "Tài khoản quản lý hoặc PIN không đúng (hoặc quản lý chưa đặt PIN)", HttpStatus.FORBIDDEN);
        }
        loginAttemptService.recordSuccess(lockKey);

        Long branchId = requester.getCurrentBranchId();
        if (approver.getRole() == Role.MANAGER && (branchId == null || !approver.getBranchIds().contains(branchId))) {
            throw new BusinessException("APPROVAL_BRANCH_FORBIDDEN",
                    "Quản lý này không thuộc chi nhánh của quầy", HttpStatus.FORBIDDEN);
        }

        purgeExpired();
        String token = UUID.randomUUID().toString();
        Instant expiresAt = Instant.now().plus(GRANT_TTL);
        grants.put(token, new Grant(purpose, approver.getId(), requester.getId(), branchId, amount, expiresAt));
        return new GrantResult(token, displayName(approver), amount, expiresAt);
    }

    /** Kiểm tra mã duyệt hoàn trả của thu ngân, trả id quản lý đã duyệt; gọi {@link #markUsed} sau khi hoàn trả xong */
    public Long checkRefundApproval(String token, User requester, Long branchId, BigDecimal refundAmount) {
        Grant g = token == null ? null : grants.get(token);
        if (g == null || g.purpose() != Purpose.REFUND || Instant.now().isAfter(g.expiresAt())) {
            throw new BusinessException("REFUND_APPROVAL_REQUIRED",
                    "Thu ngân hoàn trả cần quản lý nhập PIN duyệt", HttpStatus.FORBIDDEN);
        }
        if (!g.requesterId().equals(requester.getId()) || !java.util.Objects.equals(g.branchId(), branchId)) {
            throw new BusinessException("REFUND_APPROVAL_REQUIRED", "Mã duyệt không dành cho quầy này", HttpStatus.FORBIDDEN);
        }
        if (refundAmount.compareTo(g.maxAmount()) > 0) {
            throw new BusinessException("REFUND_APPROVAL_REQUIRED",
                    "Số tiền hoàn lớn hơn số quản lý đã duyệt, cần duyệt lại", HttpStatus.FORBIDDEN);
        }
        return g.approverId();
    }

    public void markUsed(String token) {
        if (token != null) grants.remove(token);
    }

    private void purgeExpired() {
        Instant now = Instant.now();
        grants.values().removeIf(g -> now.isAfter(g.expiresAt()));
    }

    private static boolean isApprover(User u) {
        return u.getRole() == Role.ADMIN || u.getRole() == Role.MANAGER;
    }

    private static String displayName(User u) {
        return u.getFullName() != null && !u.getFullName().isBlank() ? u.getFullName() : u.getUsername();
    }

    public record GrantResult(String token, String approverName, BigDecimal maxDiscount, Instant expiresAt) {}
}
