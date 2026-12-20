//! 使用内存 TTD1 验证协议到解释器的完整链路，不读写用户存档。
use std::sync::Arc;
use touch_compiler::{Reason, TaskPlan};
use touch_data::{Snapshot, Value};
use touch_runtime::{Error, ExecutionContext, Signal, Status};

fn words(bytes: &mut Vec<u8>, data: &[i32]) {
    for i in data {
        bytes.extend(i.to_le_bytes());
    }
}

// 手动 → FOR → 写 i → 写 sum，数据流 sum ← sum + i。
fn sample(start: i32, end: i32, step: i32, save: bool) -> Vec<u8> {
    let mut data = b"TTD1".to_vec();
    let names = [
        "root",
        "MANUAL_START",
        "FOR_LOGIC",
        "SET_VARIABLE",
        "GET_VARIABLE",
        "NUMBER_ADD",
        "EXECUTE",
        "NORMAL",
        "BOOLEAN",
        "NUMBER",
        "INTEGER",
        "DOUBLE",
        "ADD",
        "i",
        "sum",
    ];
    // 13 个启动针脚、8 个循环针脚、两个 SET、两个 GET、四个加法针脚。
    let count = 35;
    let links = [
        (4, 13),
        (14, 21),
        (19, 23),
        (22, 25),
        (27, 33),
        (29, 31),
        (30, 32),
    ];
    words(
        &mut data,
        &[
            names.len() as i32 + count + 7,
            1,
            7,
            count,
            2,
            14,
            count + 4,
        ],
    );
    for name in names {
        words(&mut data, &[name.len() as i32]);
        data.extend(name.as_bytes());
    }
    for i in 0..count + 7 {
        let id = format!("p{i:03}");
        words(&mut data, &[id.len() as i32]);
        data.extend(id.as_bytes());
    }
    words(&mut data, &[0, 0, -1, 0]);
    for (i, (kind, len)) in [(1, 13), (2, 8), (3, 4), (3, 4), (4, 1), (4, 1), (5, 4)]
        .into_iter()
        .enumerate()
    {
        let name = names.len() as i32 + count + i as i32;
        words(&mut data, &[name, name, 0, kind, 0, len]);
    }
    let mut refs = vec![];
    let mut types = vec![];
    let mut values = vec![];
    for i in 0..count + 4 {
        let id = names.len() as i32 + i;
        let uid = match i {
            23 | 30 => 13,
            27 | 29 => 14,
            _ => id,
        };
        let mut flags = i32::from(matches!(i, 4 | 14 | 19 | 20 | 22 | 26 | 29 | 30 | 33));
        let ty = match i {
            4 | 13..=15 | 20..=22 | 25 | 26 => {
                flags |= 2;
                [6, 7, 1]
            }
            16..=19 | 23 | 30 | 35 | 36 => {
                let value = match i {
                    16 => start,
                    17 => end,
                    18 => step,
                    _ => 0,
                };
                words(&mut values, &[value]);
                [9, 10, 3]
            }
            27 | 29 | 31..=33 | 37 | 38 => {
                values.extend(0f64.to_le_bytes());
                [9, 11, 6]
            }
            34 => [12, 7, 0],
            _ => {
                words(&mut values, &[i32::from(save && i == 24)]);
                [8, 7, 2]
            }
        };
        words(&mut types, &ty);
        if i < count {
            let len = refs.len();
            for (a, b) in links {
                if i == a {
                    refs.push(b);
                }
                if i == b {
                    refs.push(a);
                }
            }
            words(&mut data, &[id, uid, flags, (refs.len() - len) as i32, i]);
        }
    }
    words(&mut data, &[13, 13, 0, 35, 36, 14, 14, 0, 37, 38]);
    words(&mut data, &refs);
    data.extend(types);
    data.extend(values);
    data
}

#[test]
fn forwards_reverse_and_zero_stride() {
    for (from, to, step, expected) in [
        (1, 5, 2, vec![1, 3, 5]),
        (5, 0, -2, vec![5, 3, 1]),
        (-1, 1, 0, vec![-1, 0, 1]),
    ] {
        let plan = Arc::new(TaskPlan::decode(&sample(from, to, step, false)).unwrap());
        for _ in 0..100 {
            let run = ExecutionContext::start(plan.clone(), 0).unwrap();
            let mut trace = vec![];
            loop {
                let event = run.advance(2).unwrap();
                assert_eq!(run.trace_size().unwrap(), run.trace().unwrap().len());
                trace.extend(run.trace().unwrap());
                if event.status == Status::End {
                    break;
                }
                assert_eq!(event.status, Status::Yield);
            }
            let mut reference = vec![1, -1, 0, from as i64];
            let mut sum = 0.0f64;
            for &i in &expected {
                sum += i as f64;
                reference.extend([2, 0, i, i, 3, 1, sum.to_bits() as i64, i]);
            }
            assert_eq!(trace, reference);
        }
    }
}

// Java 的 int 加减一步后再比较。即使 abs(MIN_VALUE) 仍为负，也按声明的起止方向判断。
#[test]
fn current_wrap_matches_java_before_bound_check() {
    let hi = i32::MAX;
    let lo = i32::MIN;
    for (from, to, step, expected) in [
        (hi - 1, hi, 1, [hi - 1, hi, lo, lo + 1]),
        (lo + 1, lo, -1, [lo + 1, lo, hi, hi - 1]),
        (hi - 1, hi, 2, [hi - 1, lo, lo + 2, lo + 4]),
        (0, hi, lo, [0, lo, 0, lo]),
        (0, lo, lo, [0, lo, 0, lo]),
    ] {
        let plan = Arc::new(TaskPlan::decode(&sample(from, to, step, false)).unwrap());
        let run = ExecutionContext::start(plan, 0).unwrap();
        let mut sum = 0.0;
        for (i, value) in expected.iter().copied().enumerate() {
            // 第一次加上 FOR 入口，之后每批恰好跨一轮，验证批次边界的符号扩展。
            let budget = if i == 0 { 3 } else { 2 };
            let event = run.advance(budget).unwrap();
            assert_eq!(event.status, Status::Yield);
            assert_eq!(event.steps, 3 + 2 * i as u32);
            let trace = run.trace().unwrap();
            sum += f64::from(value);
            let raw = i64::from(value);
            assert_eq!(
                &trace[trace.len() - 8..],
                &[2, 0, raw, raw, 3, 1, sum.to_bits() as i64, raw]
            );
        }
        run.signal(Signal::Stop).unwrap();
        assert_eq!(run.advance(1).unwrap().status, Status::Stopped);
    }
}

// 与 EngineComputeDeviceTest.nonFiniteResults 相同的写入顺序。有限数相加在第二轮才溢出。
// 保留前一轮、当轮写 i 和失败公式的原值，使 Java 在发布输出后的复制点报错。
#[test]
fn overflow_yields_last_output_without_speculative_later_writes() {
    for sign in [1.0, -1.0] {
        let mut s = Snapshot::decode(&sample(1, 4, 1, false)).unwrap();
        s.pins[32].links = 0..0;
        let term = sign * f64::MAX;
        assert!(s.values.set(32, Value::F64(term)));
        let plan = Arc::new(TaskPlan::compile(&s).unwrap());
        for budget in [1, 3, 4096] {
            let run = ExecutionContext::start(plan.clone(), 0).unwrap();
            let mut trace = vec![];
            let event = loop {
                let event = run.advance(budget).unwrap();
                trace.extend(run.trace().unwrap());
                if event.status != Status::Yield {
                    break event;
                }
            };
            assert_eq!(
                (event.status, event.action, event.steps),
                (Status::Stopped, 3, 5)
            );
            assert_eq!(
                trace,
                [
                    1,
                    -1,
                    0,
                    1,
                    2,
                    0,
                    1,
                    1,
                    3,
                    1,
                    term.to_bits() as i64,
                    1,
                    2,
                    0,
                    2,
                    2,
                    3,
                    1,
                    (sign * f64::INFINITY).to_bits() as i64,
                    2,
                ]
            );
            assert_eq!(run.advance(1), Err(Error::Stale));
        }
    }
}

// 特殊常量可由 TTD1 测试直接提供。它们不属于 Java 正常复制入图之后才产生的算术溢出。
#[test]
fn direct_nonfinite_fixture_is_distinct_from_arithmetic_overflow() {
    for input in [f64::NAN, f64::NEG_INFINITY, f64::INFINITY] {
        let mut s = Snapshot::decode(&sample(1, 1, 1, false)).unwrap();
        s.pins[32].links = 0..0;
        assert!(s.values.set(32, Value::F64(input)));
        let run = ExecutionContext::start(Arc::new(TaskPlan::compile(&s).unwrap()), 0).unwrap();
        let event = run.advance(8).unwrap();
        assert_eq!((event.status, event.steps), (Status::End, 3));
        let trace = run.trace().unwrap();
        assert_eq!(trace.len(), 12);
        let value = f64::from_bits(trace[10] as u64);
        assert!(value == input || value.is_nan() && input.is_nan());
    }
}

#[test]
fn guard_wraps_and_concurrent_stop() {
    for (from, to, step) in [
        (1, 100_000, 1),
        (i32::MAX, i32::MAX, 1),
        (i32::MIN, i32::MAX, i32::MIN),
    ] {
        let plan = Arc::new(TaskPlan::decode(&sample(from, to, step, false)).unwrap());
        let run = ExecutionContext::start(plan.clone(), 0).unwrap();
        let stopped = ExecutionContext::start(plan.clone(), 0).unwrap();
        stopped.signal(Signal::Stop).unwrap();
        assert_eq!(stopped.advance(1).unwrap().steps, 0);
        let mut count = 0;
        loop {
            let event = run.advance(i32::MAX).unwrap();
            let trace = run.trace().unwrap();
            assert!(trace.len() <= 4096 * 4);
            count += trace.len() / 4;
            if event.status == Status::Yield {
                continue;
            }
            assert_eq!(
                (event.status, event.steps, count),
                (Status::Stopped, 200001, 200001)
            );
            assert_eq!(trace[trace.len() - 4], 3);
            break;
        }
    }
}

#[test]
fn persistent_writes_never_compile() {
    let e = TaskPlan::decode(&sample(1, 10, 1, true)).unwrap_err();
    assert_eq!((e.reason, e.action), (Reason::Dependency, 2));
}
