//! 每个实例独立保存循环当前值、本地变量和待交付通知。每批最多 4096 步。
use touch_compiler::{Formula, Loop, Operand, Operation, Slot, Source};

// Java Math.round(double) 的半值向正无穷取整。不能先加 0.5，紧邻半值的浮点数会二次舍入。
// 先按 Java long 饱和转换，再按 (int) 取低 32 位。NaN 转 0，正负无穷分别转 -1 和 0。
fn round_to_int(value: f64) -> i32 {
    let integer = value.trunc();
    let fraction = value - integer;
    let rounded = if fraction >= 0.5 {
        integer + 1.0
    } else if fraction < -0.5 {
        integer - 1.0
    } else {
        integer
    };
    rounded as i64 as i32
}

pub(super) struct StoreResult {
    pub(super) ops: u64,
    pub(super) copy_failed: bool,
}

pub(super) struct Frame {
    current: i32,
    variables: Box<[Slot]>,
    pub(super) trace: Vec<i64>,
}

impl Frame {
    pub(super) fn new(plan: &Loop) -> Self {
        Self {
            current: plan.from,
            variables: plan.initial.clone(),
            trace: Vec::new(),
        }
    }

    pub(super) fn enter(&mut self, pc: i32) {
        self.trace
            .extend_from_slice(&[pc as i64, -1, 0, self.current as i64]);
    }

    fn load(&self, op: Operand) -> Slot {
        match op {
            Operand::Constant(v) => v,
            Operand::Load(i) => self.variables[i as usize],
            Operand::Current => Slot::Integer(self.current),
        }
    }

    fn eval(&self, formula: &Formula) -> Slot {
        let mut values = formula.inputs.iter().map(|v| match self.load(*v) {
            Slot::Integer(i) => i as f64,
            Slot::Double(bits) => f64::from_bits(bits),
        });
        let result = match formula.op {
            Operation::Abs => values.next().unwrap().abs(),
            Operation::Round => return Slot::Integer(round_to_int(values.next().unwrap())),
            // ceil/floor 之后直接转 Java int，越界截到 i32 边界，与先转 long 的 round 不同。
            Operation::Ceil => return Slot::Integer(values.next().unwrap().ceil() as i32),
            Operation::Floor => return Slot::Integer(values.next().unwrap().floor() as i32),
            Operation::Add => values.fold(0.0, |a, b| a + b),
            Operation::Mul => values.fold(1.0, |a, b| a * b),
            Operation::Sub | Operation::Div | Operation::Mod => {
                // 已在编译时确认二元运算的针脚形状。除零时返回 Java 重置后的正零。
                let a = values.next().unwrap();
                let b = values.next().unwrap();
                match formula.op {
                    Operation::Sub => a - b,
                    _ if b == 0.0 => 0.0,
                    Operation::Div => a / b,
                    _ => a % b,
                }
            }
        };
        Slot::Double(result.to_bits())
    }

    // 仅在结果非有限时检查原始操作数。直接协议输入的 NaN/无穷不属于有限输入的计算溢出。
    fn overflowed(&self, formula: &Formula, value: Slot) -> bool {
        let finite = |v| match v {
            Slot::Integer(_) => true,
            Slot::Double(bits) => f64::from_bits(bits).is_finite(),
        };
        !finite(value) && formula.inputs.iter().all(|op| finite(self.load(*op)))
    }

    pub(super) fn store(&mut self, plan: &Loop, pc: i32, id: u32) -> StoreResult {
        let assignment = &plan.stores[id as usize];
        let (value, ops, copy_failed) = match assignment.source {
            Source::Direct(op) => (self.load(op), 1, false),
            Source::Formula(index) => {
                let f = &plan.formulas[index as usize];
                let value = self.eval(f);
                (value, 2 * f.inputs.len() as u64, self.overflowed(f, value))
            }
        };
        // Java 先发布计算输出，复制给 SET 的输入针脚时才拒绝非有限结果。
        // 失败行仍需交回 Java 定位动作与针脚，原变量保留上一次成功值。
        if !copy_failed {
            self.variables[assignment.target as usize] = value;
        }
        let raw = match value {
            Slot::Integer(i) => i as i64,
            Slot::Double(bits) => bits as i64,
        };
        self.trace.extend_from_slice(&[
            pc as i64,
            assignment.target as i64,
            raw,
            self.current as i64,
        ]);
        StoreResult {
            ops: ops + u64::from(!copy_failed),
            copy_failed,
        }
    }

    /// 与 Java int 溢出及 Math.abs(MIN_VALUE) 一致。每次迭代至少消耗一个业务步。
    pub(super) fn next(&mut self, plan: &Loop) -> bool {
        let step = if plan.step == 0 {
            1
        } else {
            plan.step.wrapping_abs()
        };
        let ascending = plan.from <= plan.to;
        let next = if ascending {
            self.current.wrapping_add(step)
        } else {
            self.current.wrapping_sub(step)
        };
        if (ascending && next <= plan.to) || (!ascending && next >= plan.to) {
            self.current = next;
            true
        } else {
            false
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn evaluate(op: Operation, values: &[f64]) -> f64 {
        let frame = Frame {
            current: 0,
            variables: Box::new([]),
            trace: vec![],
        };
        let inputs = values
            .iter()
            .map(|v| Operand::Constant(Slot::Double(v.to_bits())))
            .collect();
        let Slot::Double(bits) = frame.eval(&Formula { op, inputs }) else {
            panic!("公式结果必须为 double")
        };
        f64::from_bits(bits)
    }

    #[test]
    fn division_modulo_signed_zero_and_special_values() {
        assert_eq!(evaluate(Operation::Abs, &[-0.0]).to_bits(), 0);
        assert_eq!(evaluate(Operation::Abs, &[-123.5]), 123.5);
        assert_eq!(
            evaluate(Operation::Abs, &[f64::NEG_INFINITY]),
            f64::INFINITY
        );
        assert!(evaluate(Operation::Abs, &[f64::NAN]).is_nan());
        for op in [Operation::Mod, Operation::Div] {
            for zero in [0.0, -0.0] {
                assert_eq!(evaluate(op, &[-5.0, zero]).to_bits(), 0);
                assert_eq!(evaluate(op, &[f64::NAN, zero]).to_bits(), 0);
            }
            assert!(evaluate(op, &[f64::NAN, 2.0]).is_nan());
        }
        assert_eq!(evaluate(Operation::Mod, &[-5.0, 3.0]), -2.0);
        assert_eq!(
            evaluate(Operation::Mod, &[-6.0, 3.0]).to_bits(),
            (-0.0f64).to_bits()
        );
        assert_eq!(
            evaluate(Operation::Div, &[f64::INFINITY, -1.0]),
            f64::NEG_INFINITY
        );
        assert_eq!(
            evaluate(Operation::Sub, &[-0.0, 0.0]).to_bits(),
            (-0.0f64).to_bits()
        );
        assert!(evaluate(Operation::Mul, &[0.0, f64::INFINITY]).is_nan());
    }

    // 余数的符号跟随被除数。输入为负零、极小值或无穷时按 Java double 原始位比较。
    #[test]
    fn signed_remainder_and_ieee_boundaries() {
        let tiny = f64::from_bits(1);
        for (a, b, expected) in [
            (-5.5, -2.0, -1.5),
            (5.5, -2.0, 1.5),
            (-5.5, 2.0, -1.5),
            (-6.0, -2.0, -0.0),
            (6.0, -2.0, 0.0),
            (-0.0, -2.0, -0.0),
            (-tiny, 1.0, -tiny),
            (-3.25, f64::INFINITY, -3.25),
            (3.25, f64::NEG_INFINITY, 3.25),
        ] {
            assert_eq!(
                evaluate(Operation::Mod, &[a, b]).to_bits(),
                expected.to_bits()
            );
        }
        for op in [Operation::Div, Operation::Mod] {
            for a in [
                -0.0,
                0.0,
                tiny,
                -tiny,
                f64::MAX,
                f64::INFINITY,
                f64::NEG_INFINITY,
            ] {
                for zero in [-0.0, 0.0] {
                    assert_eq!(evaluate(op, &[a, zero]).to_bits(), 0);
                }
            }
            assert!(evaluate(op, &[3.0, f64::NAN]).is_nan());
            assert!(evaluate(op, &[f64::INFINITY, f64::INFINITY]).is_nan());
        }
        assert!(evaluate(Operation::Mod, &[f64::NEG_INFINITY, 2.0]).is_nan());
        assert_eq!(
            evaluate(Operation::Div, &[-tiny, 2.0]).to_bits(),
            (-0.0f64).to_bits()
        );
        assert_eq!(evaluate(Operation::Div, &[tiny, -tiny]), -1.0);
        assert_eq!(
            evaluate(Operation::Div, &[3.0, f64::NEG_INFINITY]).to_bits(),
            (-0.0f64).to_bits()
        );
        assert_eq!(evaluate(Operation::Add, &[-0.0, -0.0]).to_bits(), 0);
        assert_eq!(
            evaluate(Operation::Mul, &[-0.0, 1.0]).to_bits(),
            (-0.0f64).to_bits()
        );
    }

    // 从非零变量开始，零除后必须真实写入正零，不能把提前返回误解成保留上次结果。
    #[test]
    fn zero_divisor_overwrites_the_previous_result() {
        for op in [Operation::Div, Operation::Mod] {
            for zero in [0.0f64, -0.0] {
                let plan = Loop {
                    from: -1,
                    to: 3,
                    step: 1,
                    body: 3,
                    initial: Box::new([Slot::Double((-17.5f64).to_bits())]),
                    stores: Box::new([touch_compiler::Store {
                        target: 0,
                        source: Source::Formula(0),
                    }]),
                    formulas: Box::new([Formula {
                        op,
                        inputs: Box::new([
                            Operand::Load(0),
                            Operand::Constant(Slot::Double(zero.to_bits())),
                        ]),
                    }]),
                };
                let mut frame = Frame::new(&plan);
                let result = frame.store(&plan, 3, 0);
                assert!(!result.copy_failed);
                assert_eq!(frame.variables[0], Slot::Double(0));
                assert_eq!(frame.trace, [3, 0, 0, -1]);
            }
        }
    }

    // 最终结果溢出时交付当步原始位，不能把非有限数写入局部变量或算作成功写入。
    #[test]
    fn nonfinite_copy_error_keeps_previous_variable() {
        let previous = Slot::Double(7.5f64.to_bits());
        for (op, args, result) in [
            (Operation::Add, vec![f64::MAX, f64::MAX], f64::INFINITY),
            (Operation::Sub, vec![f64::MIN, f64::MAX], f64::NEG_INFINITY),
            (
                Operation::Div,
                vec![f64::MAX, f64::from_bits(1)],
                f64::INFINITY,
            ),
            (Operation::Mul, vec![f64::MIN, 2.0], f64::NEG_INFINITY),
            (Operation::Mul, vec![f64::MAX, 2.0, 0.0], f64::NAN),
        ] {
            let inputs = args
                .iter()
                .map(|v| Operand::Constant(Slot::Double(v.to_bits())))
                .collect();
            let plan = Loop {
                from: 2,
                to: 4,
                step: 1,
                body: 3,
                initial: Box::new([previous]),
                stores: Box::new([touch_compiler::Store {
                    target: 0,
                    source: Source::Formula(0),
                }]),
                formulas: Box::new([Formula { op, inputs }]),
            };
            let mut frame = Frame::new(&plan);
            let outcome = frame.store(&plan, 3, 0);
            assert!(outcome.copy_failed);
            assert_eq!(outcome.ops, 2 * args.len() as u64);
            assert_eq!(frame.variables[0], previous);
            assert_eq!(frame.trace.len(), 4);
            assert_eq!((frame.trace[0], frame.trace[1], frame.trace[3]), (3, 0, 2));
            let actual = f64::from_bits(frame.trace[2] as u64);
            assert!(actual == result || actual.is_nan() && result.is_nan());
        }
    }

    #[test]
    fn dynamic_order_changes_rounding() {
        assert_eq!(evaluate(Operation::Add, &[1e30, 1.0, -1e30]), 0.0);
        assert_eq!(evaluate(Operation::Add, &[1e30, -1e30, 1.0]), 1.0);
        for n in [10, 50, 100, 1024] {
            let values: Vec<f64> = (1..=n).map(f64::from).collect();
            assert_eq!(
                evaluate(Operation::Add, &values),
                f64::from(n * (n + 1)) / 2.0
            );
        }
    }
}
