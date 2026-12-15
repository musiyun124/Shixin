import app.shixin.mail.VerifyCodeKt;

/** Android ICU must agree with the offline check for keywords, separators and phones. */
public final class VerifyCodeSmoke {
    private static void check(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
    }

    private static String code(String... parts) {
        return VerifyCodeKt.verificationCode(parts);
    }

    public static void main(String[] args) {
        try {
            check("483920".equals(code("您的验证码为 483920，5 分钟内有效")), "chinese keyword");
            check("123456".equals(code("验证码：１２３４５６")), "full width digits");
            check("483920".equals(code("验证码 483 920")), "space separator");
            check("483920".equals(code("验证码 483-920")), "hyphen separator");
            check("950213".equals(code("Your verification code is 950213")), "english keyword");
            check("8842".equals(code("Your security code: 8842")), "security code");
            check("4471".equals(code("One-time password 4471")), "one time password");
            check("A1B2C3".equals(code("登录码 A1B2C3")), "alphanumeric code");
            check(code("验证码已发送，请拨打 04118886666 咨询") == null, "phone is not a code");
            check(code("订单号 20240506123456 已发出") == null, "order number without keyword");
            check(code("验证码服务费的金额 1896 元") == null, "amount is not a code");
            check(code("验证码有效期至 2025年12月31日") == null, "date is not a code");
            check(code("会议安排 483920") == null, "no keyword means no code");
            check(code((String) null) == null, "null input");
            System.out.println("ART: verify code keywords, separators, full width and phone/order/amount rejection OK");
        } catch (Throwable error) {
            error.printStackTrace(System.out);
            System.exit(1);
        }
    }
}
