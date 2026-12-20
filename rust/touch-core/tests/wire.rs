//! 与 Android 测试共用的 TTCR v1 + TTD1 原始字节，无须启动 JNI。
use touch_bridge::{payload, Error, HEADER};
use touch_data::{Snapshot, Value};

const FRAME: &[u8] = include_bytes!("../../../app/src/androidTest/assets/r16/ttcr-ttd1-v1.bin");

#[test]
fn android_envelope_and_slots() {
    let bytes = payload(FRAME).unwrap();
    let task = Snapshot::decode(bytes).unwrap();
    assert_eq!(task.task("T"), Some(0));
    for (slot, name) in ["a", "b", "c", "d"].iter().enumerate() {
        assert_eq!(task.variable(0, name), Some(slot as u32));
    }
    assert_eq!(
        task.values.get(0),
        Some(Value::Text([0x4e2d, 0xd800].into()))
    );
    assert_eq!(task.values.get(1), Some(Value::Text([].into())));
    for (index, bits) in [(2, 0x8000000000000000), (3, 0x7ff8000000000042)] {
        let Some(Value::F64(value)) = task.values.get(index) else {
            panic!("double")
        };
        assert_eq!(value.to_bits(), bits);
    }
    for index in [4, 5] {
        assert_eq!(task.values.get(index), Some(Value::External(0)));
    }
    for index in [6, 7] {
        assert_eq!(task.values.get(index), Some(Value::Null));
    }
    assert_ne!(task.values.ty(6), task.values.ty(7));
}

// 双层截断独立检查。TTCR 允许头部扩展，但载荷后不能拖入额外字节。
#[test]
fn envelope_faults() {
    for end in 0..FRAME.len() {
        assert!(payload(&FRAME[..end]).is_err());
    }
    for end in HEADER..FRAME.len() {
        assert!(Snapshot::decode(&FRAME[HEADER..end]).is_err());
    }
    for (offset, value, expected) in [
        (0, 0, Error::Protocol),
        (4, 2, Error::Protocol),
        (8, 15, Error::Bounds),
        (8, u32::MAX, Error::Bounds),
        (12, u32::MAX, Error::Bounds),
    ] {
        let mut frame = FRAME.to_vec();
        frame[offset..offset + 4].copy_from_slice(&value.to_le_bytes());
        assert_eq!(payload(&frame), Err(expected));
    }
    let mut extended = FRAME.to_vec();
    extended.splice(HEADER..HEADER, [0; 4]);
    extended[8..12].copy_from_slice(&20u32.to_le_bytes());
    assert_eq!(payload(&extended), payload(FRAME));
    extended.push(0);
    assert_eq!(payload(&extended), Err(Error::Bounds));
}

// 非连续资源号、溢出、非法类型与跨表下标都要在执行前拒绝。
#[test]
fn wire_faults() {
    let bytes = payload(FRAME).unwrap();
    let parameters = bytes.len() - 36;
    let types = parameters - 8 * 12;
    let variables = types - 4 * 20;
    for (offset, value, field) in [
        (0, 0, "header"),
        (4, u32::MAX, "count"),
        (variables + 8, 1, "var.task"),
        (variables + 12, u32::MAX, "variable"),
        (types, 16, "type"),
        (types + 4, 9, "type.tag"),
        (types + 8, 255, "type.tag"),
        (parameters, u32::MAX, "length"),
        (parameters + 28, 1, "resource"),
        (parameters + 32, 2, "resource"),
    ] {
        let mut changed = bytes.to_vec();
        changed[offset..offset + 4].copy_from_slice(&value.to_le_bytes());
        assert_eq!(Snapshot::decode(&changed).unwrap_err().field, field);
    }
}
