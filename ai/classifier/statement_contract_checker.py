import re
from dataclasses import asdict, dataclass
from typing import List, Optional


@dataclass
class CheckResult:
    status: str
    page_anchor: str
    details: str
    missing_months: Optional[List[str]] = None
    review_hint: Optional[str] = None
    signature_hint_only: Optional[bool] = None
    required_months: Optional[int] = None
    found_months: Optional[List[str]] = None

    def to_dict(self):
        return {k: v for k, v in asdict(self).items() if v is not None}


class StatementContractChecker:
    def __init__(self, default_required_months: int = 3):
        self.default_required_months = max(1, int(default_required_months))
        self.month_regex = re.compile(
            r"(?:tháng\s*)?(\d{1,2})[\s/\-\.](\d{4})", re.IGNORECASE
        )
        self.signature_keywords = [
            "ký, đóng dấu", "ky, dong dau",
            "ký tên", "ky ten",
            "đóng dấu", "dong dau",
            "chữ ký", "chu ky",
            "giám đốc", "giam doc",
            "người làm đơn", "nguoi lam don",
            "ký và ghi rõ họ tên", "ky va ghi ro ho ten",
            "người đề nghị vay", "nguoi de nghi vay",
            "đại diện bên", "dai dien ben",
        ]

    def _extract_months(self, text: str) -> List[tuple]:
        months = set()
        for match in self.month_regex.finditer(text or ""):
            month, year = int(match.group(1)), int(match.group(2))
            if 1 <= month <= 12 and 2000 <= year <= 2035:
                months.add((year, month))
        return sorted(months)

    def check_statement(
        self,
        pages: List[dict],
        required_months: Optional[int] = None,
    ) -> dict:
        target_months = (
            max(1, int(required_months))
            if required_months is not None
            else self.default_required_months
        )
        if not pages:
            return CheckResult(
                status="UNKNOWN",
                page_anchor="1",
                details="Không có dữ liệu trang sao kê.",
                required_months=target_months,
            ).to_dict()

        all_text = " ".join(str(p.get("text", "") or "") for p in pages)
        found_months = self._extract_months(all_text)
        formatted_found = [f"{m:02d}/{y}" for y, m in found_months]
        first_anchor = str(pages[0].get("pageAnchor", "1"))

        if len(found_months) < target_months:
            return CheckResult(
                status="PERIOD_GAP",
                page_anchor=first_anchor,
                details=(
                    f"Chỉ tìm thấy {len(found_months)} tháng; "
                    f"cần tối thiểu {target_months} tháng liên tiếp."
                ),
                missing_months=[f"Cần {target_months} tháng liên tiếp"],
                required_months=target_months,
                found_months=formatted_found,
            ).to_dict()

        # Kiểm tra thiếu tháng ở cửa sổ liên tiếp gần nhất có độ dài target_months
        recent_months = found_months[-target_months:]
        gaps = []
        for i in range(len(recent_months) - 1):
            curr_year, curr_month = recent_months[i]
            next_year, next_month = recent_months[i + 1]
            month_diff = (next_year - curr_year) * 12 + (next_month - curr_month)
            if month_diff > 1:
                for step in range(1, month_diff):
                    gap_month = curr_month + step
                    gap_year = curr_year
                    while gap_month > 12:
                        gap_month -= 12
                        gap_year += 1
                    gaps.append(f"{gap_month:02d}/{gap_year}")

        if gaps:
            return CheckResult(
                status="PERIOD_GAP",
                page_anchor=first_anchor,
                details=(
                    f"Sao kê bị thiếu tháng liên tiếp trong kỳ yêu cầu "
                    f"({target_months} tháng)."
                ),
                missing_months=gaps,
                required_months=target_months,
                found_months=formatted_found,
            ).to_dict()

        return CheckResult(
            status="VALID",
            page_anchor=first_anchor,
            details=f"Đủ {target_months} tháng liên tiếp theo cấu hình.",
            required_months=target_months,
            found_months=formatted_found,
        ).to_dict()

    def check_contract(self, pages: List[dict]) -> dict:
        """Chỉ trả về GỢI Ý chữ ký/dấu mộc để cán bộ kiểm tra trực quan,
        tuyệt đối không khẳng định có chữ ký tươi hay dấu mộc đỏ thật."""
        if not pages:
            return CheckResult(
                status="UNKNOWN",
                page_anchor="1",
                details="Không có dữ liệu trang hợp đồng.",
                signature_hint_only=True,
                review_hint="Vui lòng kiểm tra thủ công trang cuối hợp đồng.",
            ).to_dict()

        last_page = pages[-1]
        anchor = str(last_page.get("pageAnchor", len(pages)))
        text_lower = str(last_page.get("text", "") or "").lower()

        matched_keywords = [kw for kw in self.signature_keywords if kw in text_lower]
        if not matched_keywords:
            return CheckResult(
                status="MISSING_SIGNATURE",
                page_anchor=anchor,
                details=(
                    "Không phát hiện từ khóa vùng ký/đóng dấu ở trang cuối "
                    "(chỉ là gợi ý tự động, cần cán bộ xác nhận)."
                ),
                signature_hint_only=True,
                review_hint=(
                    f"Gợi ý cán bộ mở trang {anchor} để kiểm tra trực tiếp "
                    f"chữ ký tươi và dấu mộc đỏ."
                ),
            ).to_dict()

        return CheckResult(
            status="VALID",
            page_anchor=anchor,
            details=(
                f"Phát hiện từ khóa vùng ký ({', '.join(matched_keywords[:3])}) "
                f"ở trang {anchor}. AI không khẳng định chữ ký tươi/dấu mộc đỏ — "
                f"cần cán bộ mở trang cuối đối chiếu."
            ),
            signature_hint_only=True,
            review_hint=(
                f"Gợi ý cán bộ mở trang {anchor} kiểm tra chữ ký tươi và dấu mộc đỏ."
            ),
        ).to_dict()
