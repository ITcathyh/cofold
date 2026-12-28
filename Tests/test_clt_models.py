"""Check the standalone toolchain on the same guided answers as Xcode."""
import json
from pathlib import Path
import platform
import subprocess
import sys
import tempfile

if int(platform.mac_ver()[0].split(".")[0]) < 26:
    print("Command Line Tools: running Foundation Models requires macOS 26")
    sys.exit(0)

root = Path(__file__).resolve().parents[1]
services = root / "Sources/Cra/Services"
with tempfile.TemporaryDirectory() as folder:
    temp = Path(folder).resolve()
    # The live types contain an enum, nested arrays, optionals and numeric/string guides.
    declarations = []
    for file, start, end in [
        ("InstantLinksService.swift", "enum InstantLinksFormat", "#endif"),
        ("LinkSummaryService.swift", "struct HoverCardAnswer", "extension LinkSummaryPrompt.Answer"),
    ]:
        source = (services / file).read_text()
        a = source.rindex("@available", 0, source.index(start))
        b = source.index(end, a)
        if end.startswith("extension"):
            b = source.rindex("@available", a, b)
        declarations.append(source[a:b])
    main = temp / "Sources/Cra/Services/main.swift"
    main.parent.mkdir(parents=True)
    main.write_text("import Foundation\nimport FoundationModels\n" + "\n".join(declarations) + r"""
if #available(macOS 26, *) {
    let edit = try GeneratedContent(json: #"{"title":"Docs","format":"tab","searches":[{"query":"swift","count":2}]}"#)
    let answer = try InstantLinksAnswer(edit)
    let copy = try InstantLinksAnswer(answer.generatedContent)
    precondition(copy.format == .tab && copy.searches.first?.count == 2)
    let partial = try HoverCardAnswer.PartiallyGenerated(GeneratedContent(json: #"{"blocked":false,"details":[{"label":"Price"}]}"#))
    precondition(partial.quickSummary == nil && partial.details?.first?.label == "Price" && partial.details?.first?.info == nil)
    let data = try JSONEncoder().encode([InstantLinksAnswer.generationSchema, HoverCardAnswer.generationSchema])
    print(String(decoding: data, as: UTF8.self))
}
""")

    def run(*flags):
        exe = temp / "model-test"
        # The harness cache moves temporary sources, which would break the overlay's absolute paths.
        subprocess.run(["/usr/bin/xcrun", "swiftc", "-swift-version", "5", *flags, main, "-o", exe], check=True)
        return json.loads(subprocess.check_output([exe]))

    subprocess.run([sys.executable, root / "scripts/clt-models.py", "overlay"], cwd=temp, check=True)
    overlay = run("-vfsoverlay", temp / "overlay/models.json")
    assert overlay[0]["x-order"] == ["title", "format", "searches"]
    assert overlay[1]["required"] == ["blocked", "details"]
    assert overlay[1]["properties"]["details"]["maxItems"] == 4
    if subprocess.run(["xcrun", "--find", "actool"], capture_output=True).returncode == 0:
        assert overlay == run()
    print("Command Line Tools: guided answers, nested streaming fields and schema checks passed")
