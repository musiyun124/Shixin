#![no_std]
mod attachments;
fn limit(n:i32)->i32 {if n>=1 && n<=100 {n} else {50}}
#[no_mangle]
pub extern "system" fn Java_app_shixin_mail_MainActivity_pageSize(_: *mut u8,_:*mut u8,n:i32)->i32{limit(n)}
#[test]fn pages(){assert_eq!(limit(0),50);assert_eq!(limit(100),100);assert_eq!(limit(101),50);assert_eq!(limit(32),32);}
