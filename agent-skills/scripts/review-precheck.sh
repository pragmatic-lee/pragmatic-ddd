#!/usr/bin/env bash
# =============================================================================
# review-precheck.sh — ddd-code-review 确定性预检（输出候选清单，非最终结论）
#
# 用途：扫描目标 Java 源码与 pom.xml，把机械可判的硬约束违规收集为「候选」，
#       交回 ddd-code-review / ddd-reviewer 按硬约束表逐条复核并给出五态结论。
#       候选清单不能直接当阻断项；不替代评审技能，不做业务正确性判断。
#
# 覆盖约束（候选级）：
#   1/2/3   注册表 public + 单例 / 消息码一致 / 规则容器仅注本聚合仓储
#   8       Lombok：聚合根/事件/值对象禁用 @Data/@Builder/@EqualsAndHashCode
#   9       domain 层零基础设施导入
#   12      走 execute() 模板时重复手动 satisfiesRule/throwBrokenRule*Exception()
#   13      聚合根/实体持有其他聚合根对象引用
#   15      包落点（聚合根/实体/值对象/枚举/事件/Input/参数对象/依赖声明/广播信封）
#   16      应用服务落点与读写注入黑名单
#   17      订阅契约命名 / 实现存在与命名 / 注册别名常量与注册表落点
#   18      多模块 pom 依赖方向
#   19      扇出根位次 / 保留别名
#   20      规则容器/注册表命名与结构（阻断） / public init() 与构造器调用（提醒级，不阻断）
#   22      仓储实现落位 / 应用层注入领域抽象基类（或可选端口，阻断） / 覆写 save/insert/update/remove（提醒级，不阻断）
#   23      IDependency 实现落位（DependencyAdapter vs GatewayAdapter/ClientAdapter）
#   25      广播订阅者落位 / 命名 / 显式注册
#   27      仓储/聚合上不得加 @Transactional
#   E1/E3   枚举字段进入 Input / 投影 / 条件族
#   E4      投影 / 条件族字段使用领域类型（值对象 / 子实体 / 聚合根）
#
# 用法：
#   scripts/review-precheck.sh [选项] [路径...]     # 默认扫描当前目录
#   scripts/review-precheck.sh --root . src/main/java
#   scripts/review-precheck.sh --help
#
# 退出码：0 = 扫描完成（候选非失败）；2 = 环境缺 python3 / 参数错误
# =============================================================================
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
if ! command -v python3 >/dev/null 2>&1; then
  echo "ERROR: review-precheck.sh 需要 python3" >&2
  exit 2
fi
exec python3 - "$@" <<'PY'
import os
import re
import sys
import xml.etree.ElementTree as ET

SKIP_DIRS = {".git", "target", "build", "dist", "node_modules", ".idea", ".gradle", "out", ".mvn", ".DS_Store"}

USAGE = """用法：
  scripts/review-precheck.sh [--root <dir>] [路径...]
  scripts/review-precheck.sh --help

说明：
  - 路径可为多个文件或目录（缺省当前目录）；扫描 *.java 与 pom.xml。
  - 输出的是确定性规则「候选清单」，不是最终阻断结论；须按 ddd-code-review SKILL 步骤 2/3 逐条核对。
"""


def relpath(path):
    try:
        return os.path.relpath(path).replace(os.sep, "/")
    except ValueError:
        return path.replace(os.sep, "/")


def slash(path):
    return "/" + path.replace("\\", "/")


def collect_files(paths):
    files = []
    for raw in paths:
        if os.path.isfile(raw):
            files.append(os.path.abspath(raw))
        elif os.path.isdir(raw):
            for dirpath, dirnames, filenames in os.walk(raw):
                dirnames[:] = sorted(d for d in dirnames if d not in SKIP_DIRS)
                for name in sorted(filenames):
                    if name.endswith(".java") or name == "pom.xml":
                        files.append(os.path.abspath(os.path.join(dirpath, name)))
    return sorted(set(files))


def strip_generic(type_text):
    t = re.sub(r"<.*>", "", type_text.strip())
    return t.split(".")[-1].strip()


def parse_java(path):
    text = open(path, encoding="utf-8", errors="replace").read()
    rel = relpath(path)
    slash_rel = slash(rel)
    package_match = re.search(r"^\s*package\s+([\w.]+)\s*;", text, re.M)
    package = package_match.group(1) if package_match else ""
    type_matches = list(re.finditer(r"\b(class|interface|enum|record)\s+(\w+)", text))
    kind = type_matches[0].group(1) if type_matches else ""
    name = type_matches[0].group(2) if type_matches else ""
    lines = text.splitlines()
    fname = os.path.basename(path)
    info = {
        "path": path,
        "rel": rel,
        "slash": slash_rel,
        "fname": fname,
        "text": text,
        "lines": lines,
        "package": package,
        "name": name,
        "kind": kind,
        "is_interface": kind == "interface",
        "is_agg": bool(re.search(r"\bextends\s+AggregateRoot\b", text)),
        "is_entity": bool(re.search(r"\bextends\s+AbstractEntity\b", text)),
        "is_event": bool(re.search(r"\bextends\s+BaseDomainEvent\b", text)),
        "is_vo": bool(
            re.search(r"\b(?:class|record)\s+\w+[^{;]*\bextends\s+ValueObject\b", text)
            or re.search(r"\b(?:class|record)\s+\w+[^{;]*\bimplements\s+[^{;]*\bIValueObject\b", text)
        ),
        "is_enum": bool(re.search(r"\benum\s+\w+[^{]*\bimplements\s+[^{]*\bIEnumValue\b", text)),
        "is_rule_container": bool(re.search(r"\bextends\s+EntityRule\s*<", text)),
        "is_rule_registry": bool(re.search(r"\bextends\s+BrokenRuleRegistry\b", text)),
        "is_operation_registry": bool(re.search(r"\bextends\s+OperationRegistry\b", text)),
        "is_repo_impl": bool(re.search(r"\bclass\s+\w+[^{]*\bextends\s+Abstract\w*Repository\b", text)),
        "is_broadcast_sub": bool(re.search(r"\bextends\s+AbstractBroadcastSubscriber\b", text)),
        "is_write_service": ("implements ICommandApplicationService" in text) or fname.endswith("WriteService.java"),
        "is_read_service": ("implements IQueryApplicationService" in text) or fname.endswith("ReadService.java"),
    }
    info["injected_types"] = extracted_injected_types(info)
    return info


def extracted_injected_types(info):
    text = info["text"]
    types = set()
    for m in re.finditer(
        r"^\s*(?:private|protected|public)\s+(?:final\s+)?([A-Z][\w.]*(?:<[^;]+?>)?)\s+[a-zA-Z_]\w*\s*(?:=[^;]*)?;",
        text,
        re.M,
    ):
        types.add(strip_generic(m.group(1)))
    name = info["name"]
    if name:
        for m in re.finditer(
            r"(?:public|protected)\s+" + re.escape(name) + r"\s*\(([^)]*)\)", text, re.S
        ):
            for param in m.group(1).split(","):
                mm = re.match(
                    r"\s*(?:@\w+(?:\([^)]*\))?\s*)*(?:final\s+)?([A-Z][\w.]*(?:<[^>]+>)?)\s+\w+",
                    param,
                )
                if mm:
                    types.add(strip_generic(mm.group(1)))
    return types


def strip_ns(tag):
    return tag.split("}")[-1] if isinstance(tag, str) else ""


def parse_pom(path):
    try:
        root = ET.parse(path).getroot()
    except Exception:
        return None
    artifact = None
    for child in list(root):
        if strip_ns(child.tag) == "artifactId":
            artifact = (child.text or "").strip()
            break
    deps = []
    for child in list(root):
        if strip_ns(child.tag) != "dependencies":
            continue
        for dep in list(child):
            if strip_ns(dep.tag) != "dependency":
                continue
            aid = None
            for dc in list(dep):
                if strip_ns(dc.tag) == "artifactId":
                    aid = (dc.text or "").strip()
                    break
            if aid:
                deps.append(aid)
    return artifact, deps


def module_type(artifact):
    if not artifact:
        return None
    for suffix in ("-domain", "-application", "-infrastructure", "-controller", "-bootstrap"):
        if artifact.endswith(suffix):
            return suffix[1:]
    return None


def scan(paths):
    files = collect_files(paths)
    java_files = [f for f in files if f.endswith(".java")]
    pom_files = [f for f in files if os.path.basename(f) == "pom.xml"]
    infos = [parse_java(f) for f in java_files]
    candidates = []
    seen = set()

    def add(constraint, message, info_or_path, line_no, evidence=""):
        if isinstance(info_or_path, dict):
            path = info_or_path["path"]
            rel = info_or_path["rel"]
        else:
            path = info_or_path
            rel = relpath(path)
        key = (constraint, rel, line_no, message)
        if key in seen:
            return
        seen.add(key)
        candidates.append(
            {
                "constraint": constraint,
                "message": message,
                "rel": rel,
                "line": line_no,
                "evidence": (evidence or "").strip()[:180],
            }
        )

    agg_names = {i["name"] for i in infos if i["is_agg"] and i["name"]}
    entity_names = {i["name"] for i in infos if i["is_entity"] and i["name"]}
    vo_names = {i["name"] for i in infos if i["is_vo"] and i["name"]}
    enum_names = {i["name"] for i in infos if i["is_enum"] and i["name"]}
    event_names = {i["name"] for i in infos if i["is_event"] and i["name"]}
    domain_value_types = agg_names | entity_names | vo_names

    # 1) per-file checks
    for info in infos:
        text = info["text"]
        lines = info["lines"]
        name = info["name"]
        s = info["slash"]
        in_domain = "/domain/" in s
        in_application = "/application/" in s
        in_infrastructure = "/infrastructure/" in s

        # 8 Lombok on aggregate/event/value object
        if info["is_agg"] or info["is_event"] or info["is_vo"]:
            for idx, line in enumerate(lines, 1):
                if re.match(r"\s*@(Data|Builder|EqualsAndHashCode)\b", line):
                    add("8", "聚合根 / 事件 / 值对象禁用 @Data/@Builder/@EqualsAndHashCode", info, idx, line)

        # 9 domain imports
        if in_domain:
            forbidden_import = re.compile(
                r"^\s*import\s+(org\.springframework|org\.apache\.ibatis|org\.apache\.rocketmq|"
                r"org\.apache\.kafka|java\.net\.http|okhttp3|retrofit2|feign|javax\.persistence|jakarta\.persistence)"
            )
            for idx, line in enumerate(lines, 1):
                if forbidden_import.match(line):
                    add("9", "domain 层禁止基础设施依赖导入", info, idx, line)

        # 13 cross-aggregate aggregate root field
        if info["is_agg"] or info["is_entity"]:
            others = [n for n in agg_names if n != name]
            for idx, line in enumerate(lines, 1):
                stripped = line.strip()
                if stripped.startswith(("//", "*", "/*", "import ")):
                    continue
                for other in others:
                    if re.search(
                        r"^\s*(?:private|protected|public)\s+(?:final\s+)?(?:List\s*<|Set\s*<)?"
                        + re.escape(other)
                        + r"\b",
                        line,
                    ):
                        add("13", f"聚合根 / 实体不得持有其他聚合根对象引用（{other}），跨聚合只持 ID", info, idx, line)

        # 15 package placement
        if info["is_agg"] or info["is_entity"]:
            if not (in_domain and "/model/" in s):
                add("15", "聚合根 / 实体应落 domain/{agg}/model/", info, 1, info["package"])
        if info["is_vo"]:
            if not (in_domain and "/model/valueobject/" in s):
                add("15", "值对象应落 domain/{agg}/model/valueobject/", info, 1, info["package"])
        if info["is_enum"]:
            if not (in_domain and "/model/enums/" in s):
                add("15", "枚举值对象应落 domain/{agg}/model/enums/", info, 1, info["package"])
        if info["is_event"]:
            if not (in_domain and "/event/" in s):
                add("15", "领域事件应落 domain/{agg}/event/", info, 1, info["package"])
        if re.search(r"\bextends\s+AggregateMessageEnvelope\b", text):
            if not (in_domain and "/broadcast/" in s):
                add("15", "广播信封应落 domain/{agg}/broadcast/", info, 1, info["package"])
        if name.endswith("Input"):
            if not (in_application and "/input/" in s):
                add("15", "Input 应落 application/{agg}/input/（不得放 domain 或其他目录）", info, 1, info["package"])
        if "implements IParamObject" in text and in_domain and "/param/" not in s:
            add("15", "领域参数对象（IParamObject）应落 domain/{agg}/param/", info, 1, info["package"])
        if "IExternalDependency" in text or "@ExternalDependency" in text:
            if not (in_domain and "/dependency/" in s):
                add("15", "外部依赖声明接口应落 domain/{agg}/dependency/", info, 1, info["package"])

        # 20 rule container
        if info["is_rule_container"]:
            if name and not name.endswith("Rule"):
                add("20", "规则容器命名应为 {Agg}Rule", info, 1, name)
            for idx, line in enumerate(lines, 1):
                if re.search(r"\b(?:protected|private)\s+void\s+init\s*\(", line):
                    add("20", "【提醒级/Advisory，不阻断】规则容器 init() 建议为 public（reset() 依赖它重建规则）", info, idx, line)
                if re.search(r"\bregisterRules\s*\(", line):
                    add("20", "【提醒级/Advisory，不阻断】规则容器建议不要另造私有 registerRules()，改在 public void init() 中 addRule", info, idx, line)
            if not re.search(r"public\s+void\s+init\s*\(", text):
                add("20", "【提醒级/Advisory，不阻断】规则容器建议覆写 public void init() 注册不变量", info, 1, "")
            else:
                without_decl = re.sub(r"public\s+void\s+init\s*\([^)]*\)", "", text)
                if not re.search(r"\binit\s*\(\s*\)\s*;", without_decl):
                    add("20", "【提醒级/Advisory，不阻断】规则容器构造器建议主动调用一次 init()", info, 1, "")
            # 3 inject only own Abstract{Agg}Repository (or optional I{Agg}Repository)
            own = name[:-4] if name and name.endswith("Rule") else ""
            allowed = {"Abstract" + own + "Repository", "I" + own + "Repository"} if own else set()
            for tname in sorted(info["injected_types"]):
                if tname.endswith("Repository") and own and tname != "IRepository":
                    if tname not in allowed:
                        add(
                            "3",
                            f"规则容器仅可按需注入本聚合 Abstract{own}Repository（或可选端口 I{own}Repository）供 supplyOldEntity（发现 {tname}）",
                            info,
                            1,
                            tname,
                        )

        # 20 / 1 / 2 registries
        if info["is_rule_registry"]:
            if not re.search(r"\bpublic\s+class\s+\w+", text):
                add("1", "规则注册表类必须 public", info, 1, "")
            if "INSTANCE" not in text:
                add("1", "规则注册表需暴露 INSTANCE 单例", info, 1, "")
            if name and not name.endswith("RuleRegistry"):
                add("20", "规则注册表命名应为 {Agg}RuleRegistry（不得沿用 BrokenRuleRegistry）", info, 1, name)
            for m in re.finditer(
                r"\b(?:public\s+)?static\s+final\s+MessageCode\s+(\w+)\s*=\s*MessageCode\.of\(\s*\"([^\"]+)\"",
                text,
            ):
                field, code = m.group(1), m.group(2)
                line_no = text[: m.start()].count("\n") + 1
                if field != code:
                    add("2", f"消息码常量名与 localCode 不一致：{field} vs {code}", info, line_no, m.group(0))
                if not re.match(r"^[A-Z][A-Z0-9_]*$", code):
                    add("2", f"消息码 localCode 应为全大写下划线：{code}", info, line_no, m.group(0))
        if info["is_operation_registry"]:
            if not re.search(r"\bpublic\s+class\s+\w+", text):
                add("1", "操作注册表类必须 public", info, 1, "")
            if "INSTANCE" not in text:
                add("1", "操作注册表需暴露 INSTANCE 单例", info, 1, "")
            for m in re.finditer(
                r"\b(?:public\s+)?static\s+final\s+EntityOperation\s+(\w+)\s*=\s*EntityOperation\.of\(\s*\"([^\"]+)\"",
                text,
            ):
                field, code = m.group(1), m.group(2)
                if field != code:
                    add("2", f"操作码常量名与 code 不一致：{field} vs {code}", info, text[: m.start()].count("\n") + 1, m.group(0))

        # 12 duplicate template validation calls in write services
        if info["is_write_service"]:
            for idx, line in enumerate(lines, 1):
                if "satisfiesRule(" in line or re.search(r"\bthrowBrokenRule\w*Exception\s*\(", line):
                    add(
                        "12",
                        "走 execute()/UnitOfWork 模板时不得重复手动 satisfiesRule / throwBrokenRule*Exception()（仅非模板路径允许）",
                        info,
                        idx,
                        line,
                    )

        # 16 service placement & injection whitelist
        if info["is_write_service"]:
            if in_application and "/service/" in s:
                add("16", "WriteService 应落 application/{agg}/ 根层，不进 service/", info, 1, "")
            for tname in sorted(info["injected_types"]):
                if tname.endswith(("Source", "Projector", "Reducer", "Client")):
                    add("16", f"写侧禁止注入投影源 / Projector / Reducer / ES·Redis 客户端（发现 {tname}）", info, 1, tname)
                if tname.endswith("Repository") and tname != "IRepository" \
                        and not tname.startswith("Abstract") and not tname.startswith("I"):
                    add("22", f"写侧仓储须注入领域抽象基类 Abstract{{Agg}}Repository（或可选端口 I{{Agg}}Repository），不注入基础设施实现（发现 {tname}）", info, 1, tname)
                if tname.endswith("ReadService"):
                    add("16", "写读服务互不注入（写侧出现 ReadService 依赖）", info, 1, tname)
        if info["is_read_service"]:
            if in_application and "/service/" in s:
                add("16", "ReadService 应落 application/{agg}/ 根层，不进 service/", info, 1, "")
            for tname in sorted(info["injected_types"]):
                if (
                    tname == "IEventManager"
                    or tname.endswith("Updater")
                    or tname.endswith("WriteService")
                    or tname.endswith("Repository")
                ):
                    add("16", f"读侧禁止注入写仓储 / IEventManager / Updater / WriteService（发现 {tname}）", info, 1, tname)

        # 22 repository implementation
        if info["is_repo_impl"]:
            if "/infrastructure/" not in s:
                add("22", "仓储实现应落 infrastructure/persistent/{agg}/repository/", info, 1, info["package"])
            for idx, line in enumerate(lines, 1):
                if re.match(r"\s*(?:public|protected)\s+[\w<>\[\], ?]+\s+(save|insert|update|remove)\s*\(", line):
                    add("22", "【提醒级/Advisory，不阻断】仓储覆写 save/insert/update/remove 绕过父类模板，建议改由 AbstractRepository 统一触发 triggerDataSyncHook", info, idx, line)

        # 27 @Transactional
        if "@Transactional" in text:
            target = in_domain or info["is_agg"] or info["is_entity"] or info["is_vo"] or info["is_repo_impl"] or "Repository" in info["fname"]
            if target:
                for idx, line in enumerate(lines, 1):
                    if "@Transactional" in line:
                        add("27", "事务由执行器经 TransactionOperations 编程式开启；仓储 / 聚合 / 领域层不得加 @Transactional", info, idx, line)

        # 23 dependency impl placement
        if not info["is_interface"] and re.search(r"\bimplements\s+[^{]*\bI[A-Za-z0-9_]*Dependency\b", text):
            stem = os.path.splitext(info["fname"])[0]
            if stem.endswith("DependencyAdapter"):
                if not in_application:
                    add("23", "同应用内聚合的 IDependency 实现（DependencyAdapter）应落 application/{agg}/dependency/", info, 1, info["package"])
            elif stem.endswith(("GatewayAdapter", "ClientAdapter")):
                if "/infrastructure/dependency/" not in s:
                    add("23", "跨应用边界的 IDependency 实现（GatewayAdapter/ClientAdapter）应落 infrastructure/dependency/{agg}/", info, 1, info["package"])

        # 25 broadcast subscriber
        if info["is_broadcast_sub"]:
            if "/infrastructure/broadcast/" not in s:
                add("25", "广播订阅者应落 infrastructure/broadcast/{agg}/", info, 1, info["package"])
            if name and not name.endswith("BroadcastSubscriber"):
                add("25", "广播订阅者命名应为 {Agg}{动作}BroadcastSubscriber", info, 1, name)

        # 17 IHandle impl in subscriber/
        if "/subscriber/" in s and "implements IHandle" in text:
            add("17", "IHandle 实现应留 application/{agg}/service/；subscriber/ 只放 {Agg}EventSubscriberRegistry", info, 1, name)

        # subscription registration lines
        if "registerSubscriber(" in text:
            if "/subscriber/" in s and name and not name.endswith("EventSubscriberRegistry"):
                add("17", "subscriber/ 下注册表命名应为 {Agg}EventSubscriberRegistry", info, 1, name)
            for m in re.finditer(
                r"registerSubscriber\s*\(\s*([^,]+?)\s*,\s*([A-Za-z_][\w.]*?)\.class\s*,\s*([A-Za-z_][\w.]*)",
                text,
            ):
                alias, event_cls, impl = m.group(1).strip(), m.group(2), m.group(3)
                line_no = text[: m.start()].count("\n") + 1
                if alias.startswith('"'):
                    add("17", "订阅别名应收口常量类，不写字面量", info, line_no, alias)
                    lit = alias.strip('"')
                    if lit in ("_root_", "__dispatch__"):
                        add("19", f"业务不得不占用框架保留别名 {lit}", info, line_no, alias)
                if "/subscriber/" in s and impl.endswith("BroadcastSubscriber"):
                    add("25", "广播订阅注册应在广播装配（infrastructure/broadcast/{agg}/），不得放进 {Agg}EventSubscriberRegistry", info, line_no, m.group(0))
        if "registerFanoutRoot(" in text:
            roots = [
                (m.start(), m.group(1))
                for m in re.finditer(r"registerFanoutRoot\s*\(\s*([A-Za-z_][\w.]*)\.class", text)
            ]
            first_root = {}
            for pos, ev in roots:
                first_root.setdefault(ev, pos)
            for m in re.finditer(r"registerSubscriber\s*\(\s*[^,]+?,\s*([A-Za-z_][\w.]*)\.class\s*,", text):
                ev = m.group(1)
                if ev in first_root and m.start() < first_root[ev]:
                    add(
                        "19",
                        f"registerFanoutRoot({ev}.class) 必须早于该事件第一个 registerSubscriber",
                        info,
                        text[: m.start()].count("\n") + 1,
                        m.group(0),
                    )

        # E1/E3/E4 projection & input field types
        fname = info["fname"]
        is_input = "/input/" in s or fname.endswith("Input.java")
        is_projection_like = fname.endswith("Projection.java") or (
            "/projection/" in s and fname.endswith(("Query.java", "Criteria.java"))
        )
        if is_input or is_projection_like:
            for idx, line in enumerate(lines, 1):
                m = re.match(r"\s*(?:private|protected|public)\s+(?:final\s+)?(.+?)\s+([a-zA-Z_]\w*)\s*(?:=[^;]*)?;", line)
                if not m:
                    continue
                type_expr = m.group(1)
                for tname in sorted(domain_value_types - ({name} if name else set())):
                    if re.search(r"(?<![\w.])" + re.escape(tname) + r"(?![\w])", type_expr):
                        if is_projection_like:
                            add("E4", f"投影 / 条件字段禁用领域类型 {tname}，应展开为扁平基础字段", info, idx, line)
                for ename in sorted(enum_names - ({name} if name else set())):
                    if re.search(r"(?<![\w.])" + re.escape(ename) + r"(?![\w])", type_expr):
                        if is_input:
                            add("E1", f"Input 中枚举应转基础类型（{ename}），不用枚举类型本身", info, idx, line)
                        elif is_projection_like:
                            add("E3", f"投影 / 条件中枚举应降级为基础类型（{ename}）", info, idx, line)

    # 2) subscription contracts & implementations (cross-file)
    contracts = []
    for info in infos:
        for m in re.finditer(r"@DomainService\s*\(([^)]*)\)", info["text"]):
            if "EVENT_SUBSCRIBER" in m.group(1) and info["is_interface"] and info["name"]:
                iface = info["name"]
                line_no = info["text"][: m.start()].count("\n") + 1
                contracts.append((iface, info, line_no))
                if not (iface.startswith("I") and iface.endswith("Handle")):
                    add("17", f"订阅契约命名应为 I{{事件}}{{业务意图}}Handle（当前 {iface}）", info, line_no, "")
    for iface, src_info, line_no in contracts:
        impls = [i for i in infos if re.search(r"\bimplements\s+[^{]*\b" + re.escape(iface) + r"\b", i["text"])]
        if not impls:
            add("17", f"未找到 {iface} 的实现（缺实现或不在扫描范围）", src_info, line_no, "")
        for imp in impls:
            if iface.startswith("I") and imp["name"] and imp["name"] != iface[1:]:
                add("17", f"订阅实现类名应为接口去 I：{iface[1:]}（当前 {imp['name']}）", imp, 1, "")
            if "@Component" not in imp["text"]:
                add("17", f"{iface} 实现应按 category 约定标注 @Component", imp, 1, "")

    # 3) broadcast registration presence
    register_text = "\n".join(i["text"] for i in infos)
    for info in infos:
        if not info["is_broadcast_sub"] or not info["name"]:
            continue
        cname = info["name"]
        decap = cname[:1].lower() + cname[1:] if cname else cname
        if not re.search(
            r"registerSubscriber\s*\([^)]*\b(?:" + re.escape(cname) + "|" + re.escape(decap) + r")\b",
            register_text,
        ):
            add("25", f"未发现 {cname} 的显式 registerSubscriber 注册（缺注册或不在扫描范围）", info, 1, "")

    # 4) pom module dependency direction (18)
    for path in pom_files:
        parsed = parse_pom(path)
        if not parsed:
            continue
        artifact, deps = parsed
        self_type = module_type(artifact)
        if not self_type:
            continue
        pom_lines = open(path, encoding="utf-8", errors="replace").read().splitlines()
        for dep in deps:
            dep_type = module_type(dep)
            violation = None
            if self_type in ("application", "controller") and dep_type == "infrastructure":
                violation = f"{self_type} 模块 {artifact} 不得依赖基础设施模块 {dep}"
            elif self_type == "infrastructure" and dep_type == "application":
                violation = f"infrastructure 模块 {artifact} 不得反向依赖应用模块 {dep}"
            elif self_type == "domain" and dep != artifact and dep_type in (
                "domain",
                "application",
                "infrastructure",
                "controller",
                "bootstrap",
            ):
                violation = f"domain 模块 {artifact} 不得依赖本方模块 {dep}"
            if violation:
                line_no = 1
                for idx, line in enumerate(pom_lines, 1):
                    if f"<artifactId>{dep}</artifactId>" in line:
                        line_no = idx
                        break
                add("18", violation, path, line_no, f"<artifactId>{dep}</artifactId>")

    return candidates, infos, pom_files


def constraint_sort_key(c):
    con = c["constraint"]
    if con.isdigit():
        return (0, int(con), c["rel"], c["line"], c["message"])
    if con.startswith("E") and con[1:].isdigit():
        return (1, int(con[1:]), c["rel"], c["line"], c["message"])
    return (2, con, c["rel"], c["line"], c["message"])


def render(candidates, java_count, pom_count):
    if not candidates:
        print(f"评审预检：未发现候选（扫描 Java {java_count} 个 / pom.xml {pom_count} 个）。")
        print("说明：预检只覆盖机械可判项；仍需按 ddd-code-review SKILL 步骤 2/3 全量核对。")
        return
    print(f"评审预检候选清单（扫描 Java {java_count} 个 / pom.xml {pom_count} 个）")
    print("> 说明：以下仅为确定性规则候选，不代表最终结论；须按 ddd-code-review SKILL 步骤 2/3 逐条核对硬约束后判定。")
    print()
    print("| # | 约束 | 候选问题 | 证据 |")
    print("| --- | --- | --- | --- |")
    for idx, c in enumerate(sorted(candidates, key=constraint_sort_key), 1):
        ev = c["evidence"].replace("|", "\\|")
        loc = f"`{c['rel']}:{c['line']}`"
        if ev:
            loc += f" — `{ev}`"
        print(f"| {idx} | {c['constraint']} | {c['message']} | {loc} |")
    print()
    got = sorted({c["constraint"] for c in candidates}, key=lambda x: constraint_sort_key({"constraint": x, "rel": "", "line": 0, "message": ""}))
    print(f"候选共 {len(candidates)} 条，涉及约束：{', '.join(got)}")


def main():
    args = sys.argv[1:]
    if "--help" in args or "-h" in args:
        print(USAGE)
        return 0
    root = None
    paths = []
    i = 0
    while i < len(args):
        a = args[i]
        if a == "--root":
            if i + 1 >= len(args):
                print("ERROR: --root 需要目录参数", file=sys.stderr)
                return 2
            root = args[i + 1]
            i += 2
            continue
        paths.append(a)
        i += 1
    if root is not None:
        if not os.path.isdir(root):
            print(f"ERROR: --root 目录不存在：{root}", file=sys.stderr)
            return 2
        os.chdir(root)
    if not paths:
        paths = ["."]
    for p in paths:
        if not os.path.exists(p):
            print(f"ERROR: 路径不存在：{p}", file=sys.stderr)
            return 2
    candidates, infos, poms = scan(paths)
    render(candidates, len(infos), len(poms))
    return 0


if __name__ == "__main__":
    sys.exit(main())
PY
