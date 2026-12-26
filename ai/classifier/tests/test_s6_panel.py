"""Test that a sharp caption does not hide unreadable source images."""
from pathlib import Path
import pytest
from ai.classifier import app

DATA = Path(__file__).resolve().parents[3] / 'docs' / 'test-dataset'

@pytest.mark.parametrize('demo,expected', [(1, True), (2, True), (4, False)])
def test_panel_quality_independent_of_filename(demo, expected, tmp_path):
    pdf = next(DATA.glob(f'DEMO-{demo:02}_*/1*.pdf'))
    other = tmp_path / 'test.pdf'
    other.write_bytes(pdf.read_bytes())
    result = app.inspect_input_file(other)
    assert result['ok'] is expected
    if not expected:
        assert result['fileStatus'] == 'BLURRY'
        assert result['page_count'] == 2

def test_text_document_is_not_a_scan():
    pdf = next(DATA.glob('DEMO-05_*/*.pdf'))
    with app.fitz.open(str(pdf)) as doc:
        assert not any(app._blurred_scan_panel(page) for page in doc)
