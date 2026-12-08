"""Generate renderable synthetic documents; contains no applicant records."""
from pathlib import Path
import subprocess

destination = Path(__file__).parent / "fixtures"
destination.mkdir(exist_ok=True)
objects = [
    b"<< /Type /Catalog /Pages 2 0 R >>",
    b"<< /Type /Pages /Kids [3 0 R 4 0 R] /Count 2 >>",
    b"<< /Type /Page /Parent 2 0 R /MediaBox [0 0 400 300] /Resources << /Font << /F1 5 0 R >> >> /Contents 6 0 R >>",
    b"<< /Type /Page /Parent 2 0 R /MediaBox [0 0 400 300] /Resources << /Font << /F1 5 0 R >> >> /Contents 7 0 R >>",
    b"<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>",
]
for page in [1, 2]:
    stream = f"BT /F1 18 Tf 30 220 Td (SYNTHETIC FIXTURE - PAGE {page}) Tj ET".encode("ascii")
    objects.append(b"<< /Length " + str(len(stream)).encode() + b" >>\nstream\n" + stream + b"\nendstream")
data = bytearray(b"%PDF-1.4\n")
offsets = [0]
for index, content in enumerate(objects, 1):
    offsets.append(len(data))
    data += f"{index} 0 obj\n".encode() + content + b"\nendobj\n"
xref = len(data)
data += f"xref\n0 {len(objects) + 1}\n0000000000 65535 f \n".encode()
for offset in offsets[1:]:
    data += f"{offset:010} 00000 n \n".encode()
data += f"trailer\n<< /Size {len(objects)+1} /Root 1 0 R >>\nstartxref\n{xref}\n%%EOF\n".encode()
(destination / "fixture.pdf").write_bytes(data)
for extension in ["png", "jpeg"]:
    output = str(destination / ("fixture." + extension)).replace("'", "''")
    subprocess.run(["powershell.exe", "-NoProfile", "-Command", f"""
Add-Type -AssemblyName System.Drawing
$fixtureBitmap = New-Object System.Drawing.Bitmap 400,160
$fixtureGraphics = [System.Drawing.Graphics]::FromImage($fixtureBitmap)
$fixtureFont = New-Object System.Drawing.Font 'Arial',14
try {{
  $fixtureGraphics.Clear([System.Drawing.Color]::LightBlue)
  $fixtureGraphics.DrawString('SYNTHETIC VIEWER FIXTURE', $fixtureFont, [System.Drawing.Brushes]::Black, 20,65)
  $fixtureBitmap.Save('{output}', [System.Drawing.Imaging.ImageFormat]::{extension.upper()})
}} finally {{ $fixtureFont.Dispose(); $fixtureGraphics.Dispose(); $fixtureBitmap.Dispose() }}
"""], check=True, capture_output=True)
print("Created renderable two-page PDF, PNG and JPEG fixtures")
