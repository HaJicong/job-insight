"""技能 norm_key 规范化：Python 与 Java（Spec-3 `NormKey.java`）各实现一份，用同一组样例核对。

规则（顺序固定）：
1. NFKC（全角转半角、兼容字符折叠）；
2. 转小写；
3. 删除所有空白；
4. 删除标点与连接符，但保留 `+`、`#`（区分 C / C++ / C#）；
5. 不在这里去版本号：`ROS`/`ROS2`、`UE`/`UE5` 是不同技能，版本合并交给
   `dim_skill_alias` 的 regex 规则（如 `^python[0-9.]+$ → Python`）。
"""

from __future__ import annotations

import re
import unicodedata

_DROP_RE = re.compile(r"[\s\-_./\\·•,，、;；:：'\"`()（）\[\]【】{}<>《》!！?？|/~～@&*^%$]+")

SAMPLES = {  # 输入 → norm_key，Java 端用同一组样例核对
    "Node.js": "nodejs",
    "ＰｙＴｏｒｃｈ": "pytorch",
    "C++": "c++",
    "C#": "c#",
    "Spring Boot": "springboot",
    "Power-BI": "powerbi",
    "ASP.NET": "aspnet",
    "Prompt 工程": "prompt工程",
    "ROS2": "ros2",
    "uni-app": "uniapp",
}


def norm_key(text: str | None) -> str:
    if not text:
        return ""
    s = unicodedata.normalize("NFKC", str(text)).lower()
    return _DROP_RE.sub("", s)
