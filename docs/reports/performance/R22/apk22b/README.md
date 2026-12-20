# K70 隔离包裁剪与启动对照

同源基线 sys3 和 r8ResourcesScoped 试验，均为 Rust 计量 Release。以安装前后的应用与测试包摘要为准，R22 整合期间构建，未冻结为 R23 候选。首包 [apk22](../apk22/missing.json) 虽通过 8 项短测，仍有 8 个跨包资源字段缺失。保留该组 [独立冷启记录](../apk22/cold/summary.json)，判为不可采用。依据基线应用与测试 DEX 重新生成 app/r23-bridge.pro，再单独构建、验签、安装和计时。sys4 也已核对同一套跨包保留规则。

| 指标 | sys3 | apk22b |
|---|---:|---:|
| APK 字节 | 35,525,017 | 29,060,194 |
| 冷启动 P50，毫秒 | 373 | 369 |
| 冷启动 P95，毫秒 | 392 | 399 |
| 电池温度 P50，摄氏度 | 25.0 | 25.0 |
| 注册、脚本、JNI 和旧任务 | 8/8 | 8/8 |

正反各一批，每批每包一次预热和十次计时。节省 6,464,823 字节（18.198%），P95 增幅 1.786%。应用和测试签名相同，候选映射已匹配 DEX。242 张卡、42 个针脚注册项、36 个控件、原生库和离线模型均在核对范围内。保留 SO 原位加载，未进行低存储空间安装或删除离线依赖。未在普通 Release 启用 R8 裁剪，隔离测试不能证明交付包的全部运行和反射路径正确。

[体积分项](size.json) · [双包摘要、签名、兼容和启动证据](evidence.json) · [逐次样本](cold/cold.jsonl)

在项目根目录复核。

```powershell
$d = 'docs/reports/performance/R22'
python -X utf8 -B tools/bench/r22_apk.py "$d/apk22b/size.json" --evidence "$d/apk22b/evidence.json" --runs "$d/sys3" "$d/apk22b" --cold "$d/apk22b/cold"
```
