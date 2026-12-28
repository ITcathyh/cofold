#!/usr/bin/env python3
"""Expand Cra's answer declarations for the Command Line Tools, which ship
FoundationModels but no @Generable plug-in. Swift reads these copies through
a file overlay. Xcode builds keep using Apple's macros on the original files.
"""
import json
from pathlib import Path
import re
import sys


def expand(match):
    kind, name, body = match.groups()
    if kind == "enum":
        if len(re.findall(r"^    case [\w, ]+$", body, re.M)) != 1:
            raise ValueError(f"Expected one list of choices in {name}")
        return f"""enum {name}: String, CaseIterable, Generable {{
{body}
    static var generationSchema: GenerationSchema {{ .init(type: Self.self, anyOf: allCases.map(\\.rawValue)) }}
    var generatedContent: GeneratedContent {{ rawValue.generatedContent }}
    init(_ content: GeneratedContent) throws {{
        guard let choice = Self(rawValue: try content.value(String.self)) else {{
            throw DecodingError.dataCorrupted(.init(codingPath: [], debugDescription: "Unknown {name}"))
        }}
        self = choice
    }}
}}"""

    # Keep each property's position, optionality, description and range/count guide.
    members, schema, values, decode, partial, stream = [], [], [], [], [], []
    description = guides = ""
    for line in body.splitlines():
        if line.strip().startswith("@Guide"):
            description, constraint = re.fullmatch(r"    @Guide\(description: (.*?)(?:, (\.\w+\(.*\)))?\)", line).groups()
            description = f"description: {description}, "
            guides = f", guides: [{constraint}]" if constraint else ""
            continue
        members.append(line)
        if line.startswith("    var ") and line.endswith("{"):
            continue  # A computed property, never part of the answer.
        if not line.startswith(("    var ", "    let ")):
            continue
        key, typ = re.fullmatch(r"    var (\w+): ([\w\[\]?]+)", line).groups()
        schema.append(f'.init(name: "{key}", {description}type: {typ}.self{guides})')
        values.append(f'"{key}": {key}')
        decode.append(f'{key} = try content.value({typ}.self, forProperty: "{key}")')
        partial.append(f'let {key}: {typ.rstrip("?")}.PartiallyGenerated?')
        stream.append(f'{key} = try content.value(forProperty: "{key}")')
        description = guides = ""
    if description or not schema:
        raise ValueError(f"Missing field in {name}")
    return f"""struct {name} {{
{chr(10).join(members)}
}}

@available(macOS 26.0, *)
extension {name}: Generable {{
    static var generationSchema: GenerationSchema {{ .init(type: Self.self, properties: [{", ".join(schema)}]) }}
    var generatedContent: GeneratedContent {{ .init(properties: [{", ".join(values)}]) }}
    init(_ content: GeneratedContent) throws {{ {"; ".join(decode)} }}
    struct PartiallyGenerated: ConvertibleFromGeneratedContent {{
        {"; ".join(partial)}
        init(_ content: GeneratedContent) throws {{ {"; ".join(stream)} }}
    }}
}}"""


# Do not invalidate an incremental build when its inputs are unchanged.
def write(path, text):
    if not path.is_file() or path.read_text() != text:
        path.write_text(text)


out = Path(sys.argv[1]).resolve()
out.mkdir(parents=True, exist_ok=True)
files = []
for path in sorted(Path("Sources/Cra/Services").glob("*.swift")):
    text = path.read_text()
    if not re.search(r"^\s*@Generable\b", text, re.M):
        continue
    generated = re.sub(r"^@Generable\n(struct|enum) (\w+) \{\n(.*?)^\}", expand, text, flags=re.M | re.S)
    if re.search(r"^\s*@(Guide|Generable)\b", generated, re.M):
        raise ValueError(f"Unsupported declaration in {path}")
    dest = out / path.name
    write(dest, generated)
    files.append({"type": "file", "name": str(path.resolve()), "external-contents": str(dest)})
write(out / "models.json", json.dumps({"version": 0, "use-external-names": False, "roots": files}))
