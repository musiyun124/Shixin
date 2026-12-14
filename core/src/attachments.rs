// Limits are measured before MIME/base64 encoding. Negative means invalid or too many files.
const MIB: i32 = 1024 * 1024;
const MAX_COUNT: i32 = 10;
const OUTGOING: i32 = 8 * MIB;
const INCOMING: i32 = 12 * MIB;

fn remaining(used: i64, current: i32, adding: i32) -> i32 {
    if used < 0 || used > OUTGOING as i64 || current < 0 || current > MAX_COUNT
        || adding < 0 || adding > MAX_COUNT - current {
        -1
    } else { OUTGOING - used as i32 }
}

#[no_mangle]
pub extern "system" fn Java_app_shixin_mail_AttachmentPolicy_remaining(
    _: *mut u8, _: *mut u8, used: i64, current: i32, adding: i32,
) -> i32 { remaining(used, current, adding) }

#[no_mangle]
pub extern "system" fn Java_app_shixin_mail_AttachmentPolicy_incomingLimit(
    _: *mut u8, _: *mut u8,
) -> i32 { INCOMING }

#[test]
fn allowance() {
    assert_eq!(remaining(0, 0, 10), 8 * MIB);
    assert_eq!(remaining(700, 3, 2), OUTGOING - 700);
    assert_eq!(remaining(OUTGOING as i64, 10, 0), 0);
    for &(size, count, add) in &[(i64::MAX, 0, 1), (-1, 0, 1), (0, -1, 1), (0, 0, -1),
                                  (0, 6, 5), (0, 0, i32::MAX), (OUTGOING as i64 + 1, 1, 1)] {
        assert_eq!(remaining(size, count, add), -1);
    }
    assert_eq!(INCOMING, 12 * MIB);
}
