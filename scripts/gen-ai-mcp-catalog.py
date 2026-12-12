#!/usr/bin/env python3
"""从 :domain:messaging 的 Agent*ToolCatalog 生成服务端 MCP 工具目录。

服务端模块是独立 Gradle build，不能直接依赖 :domain:messaging，所以 55/53 个工具
的 name/description/parameters/required/risk 在这里以源码为唯一真源导出成 Kotlin。
AiMcpCatalogParityTest 会重跑本脚本并断言产物与仓库里的文件逐字一致——
工具改了却忘了重跑，测试会红，而不是让 MCP 暴露一份过期目录。

用法：python3 scripts/gen-ai-mcp-catalog.py [--check]
"""
import os
import re
import sys

REPO = __file__.rsplit("/scripts/", 1)[0]
OUT = f"{REPO}/server/src/main/kotlin/com/maodouchat/server/service/AiMcpToolCatalog.kt"
HEADER = '''package com.maodouchat.server.service

// 由 scripts/gen-ai-mcp-catalog.py 从 :domain:messaging 的 Agent*ToolCatalog 生成，
// 不要手改：改工具就重跑脚本（AiMcpCatalogParityTest 会盯着两边一致）。

enum class AiMcpRisk { READ, WRITE, SEND }

data class AiMcpParameter(
    val type: String,
    val description: String,
    val enumValues: List<String> = emptyList()
)

data class AiMcpTool(
    val name: String,
    val description: String,
    val parameters: Map<String, AiMcpParameter>,
    val required: List<String>,
    val risk: AiMcpRisk
)

val aiMcpTools: List<AiMcpTool> = listOf(
'''


def match_paren(s, i):
    depth = 0
    in_str = False
    esc = False
    for j in range(i, len(s)):
        c = s[j]
        if in_str:
            if esc:
                esc = False
            elif c == "\\":
                esc = True
            elif c == '"':
                in_str = False
        else:
            if c == '"':
                in_str = True
            elif c == "(":
                depth += 1
            elif c == ")":
                depth -= 1
                if depth == 0:
                    return j
    raise ValueError("unbalanced parentheses")


def parse_params(raw):
    raw = raw.strip()
    if raw.startswith("emptyMap"):
        return {}
    props = {}
    for m in re.finditer(r'"(\w+)"\s+to\s+Parameter\(', raw):
        start = m.end() - 1
        end = match_paren(raw, start)
        inner = raw[start + 1:end]
        lits = re.findall(r'"((?:[^"\\]|\\.)*)"', inner)
        prop = {"type": lits[0], "description": lits[1] if len(lits) > 1 else ""}
        em = re.search(r"enumValues = listOf\(([^)]*)\)", inner)
        if em:
            enums = [x.strip().strip('"') for x in em.group(1).split(",") if x.strip()]
            if enums:
                prop["enum"] = enums
        props[m.group(1)] = prop
    return props


def load_tools():
    # 只用标准库：CI 镜像里没有 rg，早先依赖它会让 --check 直接崩掉。
    root = os.path.join(REPO, "domain", "messaging", "src", "main", "kotlin")
    files = []
    for dirpath, _, filenames in os.walk(root):
        for name in filenames:
            if not name.endswith(".kt"):
                continue
            path = os.path.join(dirpath, name)
            with open(path, encoding="utf-8") as handle:
                if "= ToolSpec(" in handle.read():
                    files.append(path)
    src = "\n".join(open(f, encoding="utf-8").read() for f in sorted(files))
    by_var = {}
    for m in re.finditer(r"val (\w+) = ToolSpec\(", src):
        start = m.end() - 1
        end = match_paren(src, start)
        block = src[start + 1:end]
        name = re.search(r'name = "([^"]+)"', block).group(1)
        desc = re.search(r'description = "((?:[^"\\]|\\.)*)"', block).group(1)
        rm = re.search(r"required = (listOf\([^)]*\)|emptyList\(\))", block)
        required = []
        if rm and rm.group(1).startswith("listOf"):
            required = [x.strip().strip('"') for x in rm.group(1)[7:-1].split(",") if x.strip()]
        risk = re.search(r"risk = Risk\.(\w+)", block).group(1)
        pm = re.search(r"parameters = (emptyMap\(\)|mapOf\()", block)
        if pm and pm.group(1) == "mapOf(":
            ps = pm.end() - 1
            pe = match_paren(block, ps)
            params = parse_params(block[ps:pe + 1])
        else:
            params = {}
        by_var[m.group(1)] = {
            "name": name, "description": desc,
            "parameters": params, "required": required, "risk": risk,
        }

    catalog = open(
        f"{REPO}/domain/messaging/src/main/kotlin/com/maodouchat/domain/messaging/AgentToolCatalog.kt",
        encoding="utf-8",
    ).read()
    order = [
        x.strip().rstrip(",")
        for x in catalog.split("listOf(", 1)[1].rsplit(")", 1)[0].split("\n")
        if x.strip()
    ]
    missing = [v for v in order if v not in by_var]
    if missing:
        raise SystemExit(f"catalog 引用了未定义的工具规格：{missing}")
    return [by_var[v] for v in order]


def kotlin_str(s):
    return '"' + s.replace("\\", "\\\\").replace('"', '\\"').replace("$", "\\$") + '"'


def render(tools):
    out = [HEADER]
    for t in tools:
        out.append("    AiMcpTool(\n")
        out.append(f"        name = {kotlin_str(t['name'])},\n")
        out.append(f"        description = {kotlin_str(t['description'])},\n")
        if t["parameters"]:
            out.append("        parameters = mapOf(\n")
            for pname, p in t["parameters"].items():
                args = f"{kotlin_str(p['type'])}, {kotlin_str(p['description'])}"
                if p.get("enum"):
                    args += ", listOf(" + ", ".join(kotlin_str(x) for x in p["enum"]) + ")"
                out.append(f"            {kotlin_str(pname)} to AiMcpParameter({args}),\n")
            out.append("        ),\n")
        else:
            out.append("        parameters = emptyMap(),\n")
        if t["required"]:
            out.append("        required = listOf(" + ", ".join(kotlin_str(x) for x in t["required"]) + "),\n")
        else:
            out.append("        required = emptyList(),\n")
        out.append(f"        risk = AiMcpRisk.{t['risk']}\n")
        out.append("    ),\n")
    out.append(")\n")
    return "".join(out)


def main():
    rendered = render(load_tools())
    check = "--check" in sys.argv
    if check:
        current = open(OUT, encoding="utf-8").read() if os.path.exists(OUT) else ""
        if current != rendered:
            print("AiMcpToolCatalog.kt 与工具目录不一致，请重跑本脚本", file=sys.stderr)
            return 1
        print("AiMcpToolCatalog.kt 与工具目录一致")
        return 0
    open(OUT, "w", encoding="utf-8").write(rendered)
    print(f"wrote {OUT}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
