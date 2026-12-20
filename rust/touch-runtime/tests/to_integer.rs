//! NUMBER_TO_INT 的 TTD1 计算专用投影和 Java 整数写回。使用真实的三针脚顺序。
use std::sync::Arc;
use touch_compiler::{Reason, TaskPlan};
use touch_data::{Snapshot, Value};
use touch_runtime::{ExecutionContext, Status};

fn words(data: &mut Vec<u8>, values: &[i32]) {
    for word in values {
        data.extend(word.to_le_bytes());
    }
}

// 手动入口 → FOR → 写整数。数据由取整公式提供，None 表示原始 SINGLE_SELECT 外部引用。
fn fixture(input: f64, mode: Option<i32>) -> Vec<u8> {
    let mut data = b"TTD1".to_vec();
    let names = [
        "root",
        "MANUAL_START",
        "FOR_LOGIC",
        "SET_VARIABLE",
        "NUMBER_TO_INT",
        "EXECUTE",
        "NORMAL",
        "BOOLEAN",
        "NUMBER",
        "DOUBLE",
        "INTEGER",
        "result",
        "STRING",
        "SINGLE_SELECT",
    ];
    let base = names.len() as i32;
    // 13 + 8 + 4 + 3 个针脚，三个互连，两列变量值。
    words(&mut data, &[base + 32, 1, 4, 28, 1, 6, 30]);
    for name in names {
        words(&mut data, &[name.len() as i32]);
        data.extend(name.as_bytes());
    }
    for id in 0..32 {
        let name = format!("id{id}");
        words(&mut data, &[name.len() as i32]);
        data.extend(name.as_bytes());
    }
    words(&mut data, &[0, 0, -1, 0]);
    for (action, count) in [(1, 13), (2, 8), (3, 4), (4, 3)] {
        let key = base + 27 + action;
        words(&mut data, &[key, key, 0, action, 0, count]);
    }
    let mut values = Vec::new();
    let mut types = Vec::new();
    for i in 0..30 {
        let ty = match i {
            4 | 13..=15 | 20..=22 => [5, 6, 1],
            25 => {
                values.extend(input.to_le_bytes());
                [8, 9, 6]
            }
            26 if mode.is_none() => {
                words(&mut values, &[0]);
                [12, 13, 9]
            }
            16..=19 | 23 | 26..=29 => {
                let v = match i {
                    16..=18 => 1,
                    26 => mode.unwrap(),
                    _ => 0,
                };
                words(&mut values, &[v]);
                [8, 10, 3]
            }
            _ => {
                words(&mut values, &[0]);
                [7, 6, 2]
            }
        };
        words(&mut types, &ty);
        if i < 28 {
            let uid = if i == 23 { 11 } else { base + i };
            let out = matches!(i, 4 | 14 | 19 | 20 | 22 | 27);
            let flags = i32::from(out) | (i32::from(ty[2] == 1) << 1);
            let linked = matches!(i, 4 | 13 | 14 | 21 | 23 | 27);
            words(&mut data, &[base + i, uid, flags, i32::from(linked), i]);
        }
    }
    words(&mut data, &[11, 11, 0, 28, 29]);
    words(&mut data, &[13, 4, 21, 14, 27, 23]);
    data.extend(types);
    data.extend(values);
    data
}

fn run(plan: TaskPlan) -> Vec<i64> {
    let run = ExecutionContext::start(Arc::new(plan), 0).unwrap();
    let event = run.advance(16).unwrap();
    assert_eq!(event.status, Status::End);
    run.trace().unwrap()
}

// Java (int)Math.round 与 (int)Math.ceil/floor 在 32 位和 64 位边界的行为不同。
#[test]
fn java_round_ceil_floor_and_signed_trace() {
    let hi = i32::MAX;
    let lo = i32::MIN;
    for (input, expected) in [
        (0.0, [0, 0, 0]),
        (-0.0, [0, 0, 0]),
        (f64::from_bits(1), [0, 1, 0]),
        (-f64::from_bits(1), [0, 0, -1]),
        (0.5_f64.next_down(), [0, 1, 0]),
        (0.5, [1, 1, 0]),
        (0.5_f64.next_up(), [1, 1, 0]),
        (-0.5_f64.next_up(), [-1, 0, -1]),
        (-0.5, [0, 0, -1]),
        (-0.5_f64.next_down(), [0, 0, -1]),
        (1.5, [2, 2, 1]),
        (-1.5, [-1, -1, -2]),
        (-2.5, [-2, -2, -3]),
        (2_147_483_647.5, [lo, hi, hi]),
        (2_147_483_648.0, [lo, hi, hi]),
        (-2_147_483_648.5, [lo, lo, lo]),
        (-2_147_483_649.0, [hi, lo, lo]),
        (4_294_967_295.0, [-1, hi, hi]),
        (4_503_599_627_370_495.5, [0, hi, hi]),
        (4_503_599_627_370_497.0, [1, hi, hi]),
        ((i64::MAX as f64).next_down(), [-1024, hi, hi]),
        (i64::MAX as f64, [-1, hi, hi]),
        ((i64::MIN as f64).next_up(), [1024, lo, lo]),
        (i64::MIN as f64, [0, lo, lo]),
        (f64::MAX, [-1, hi, hi]),
        (f64::MIN, [0, lo, lo]),
        (f64::NAN, [0, 0, 0]),
        (f64::from_bits(0xfff8_0000_0000_1234), [0, 0, 0]),
        (f64::INFINITY, [-1, hi, hi]),
        (f64::NEG_INFINITY, [0, lo, lo]),
    ] {
        for (mode, value) in expected.into_iter().enumerate() {
            let bytes = fixture(input, Some(mode as i32));
            let trace = run(TaskPlan::decode(&bytes).unwrap());
            assert_eq!(
                trace,
                [1, -1, 0, 1, 2, 0, i64::from(value), 1],
                "input={input:?}, mode={mode}"
            );
        }
    }
}

// 当前值应逐次更新。固定模式不能被误当作输入操作数。
#[test]
fn reads_current_for_each_iteration() {
    let mut s = Snapshot::decode(&fixture(123.4, Some(2))).unwrap();
    assert!(s.values.set(16, Value::I32(-1)));
    s.pins[25].links = 6..7;
    s.links.push(19);
    let trace = run(TaskPlan::compile(&s).unwrap());
    assert_eq!(trace, [1, -1, 0, -1, 2, 0, -1, -1, 2, 0, 0, 0, 2, 0, 1, 1]);
}

#[test]
fn rejects_external_linked_or_invalid_mode_and_wrong_slots() {
    for mode in [None, Some(-1), Some(3), Some(i32::MAX)] {
        let error = TaskPlan::decode(&fixture(1.0, mode)).unwrap_err();
        assert_eq!(
            (error.reason, error.action, error.pin),
            (Reason::Pin, 3, 26)
        );
    }
    let reject = |edit: fn(&mut Snapshot), pin| {
        let mut s = Snapshot::decode(&fixture(3.5, Some(0))).unwrap();
        edit(&mut s);
        let error = TaskPlan::compile(&s).unwrap_err();
        assert_eq!((error.action, error.pin), (3, pin));
    };
    reject(|s| s.pins[26].out = true, 26);
    reject(|s| s.pins[26].dynamic = true, 26);
    reject(|s| s.pins[26].vertical = true, 26);
    reject(|s| s.pins[26].links = 4..5, 26);
    reject(|s| s.pins[26].value = 25, 26);
    reject(|s| s.pins[25].value = 26, 25);
    reject(|s| s.pins[25].out = true, 25);
    reject(|s| s.pins[27].value = 25, 27);
    reject(|s| s.pins[27].out = false, 27);
    reject(|s| s.actions[3].pins.end = 27, 25);
    let mut s = Snapshot::decode(&fixture(1.5, Some(1))).unwrap();
    s.variables[0].value = 25;
    s.variables[0].saved = 25;
    s.pins[23].value = 25;
    let error = TaskPlan::compile(&s).unwrap_err();
    assert_eq!(
        (error.reason, error.action, error.pin),
        (Reason::Dependency, 2, 23)
    );
}
