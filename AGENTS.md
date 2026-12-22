# AGENTS.md

AI 개발 도구(Claude Code, Codex 등)가 작업 전에 확인할 공통 지침과 문서 탐색 순서다.

## 문서 읽기 순서

1. [README.md](README.md)에서 실행 방법과 현재 구현 범위를 확인한다
2. [docs/README.md](docs/README.md)에서 작업별로 읽을 문서를 확인한다
3. 현재 작업과 관련된 문서만 골라 읽는다
4. 코드를 고칠 때는 그 도메인 폴더(`src/main/java/.../domain/{도메인}/`)의 `AGENTS.md`를 먼저 본다. 자세한 결정과 배경은 [docs/domains/](docs/domains/)에 있다

## 공통 지침

- 문서에 정해진 규칙을 따른다. 문서에 없는 규칙은 임의로 정하지 않고 먼저 확인한다
- 이 파일과 `docs/`의 규칙 문서에는 잘 바뀌지 않는 규칙만 둔다. API 명세·기획은 Notion이 원본이다
  - API 명세: Notion BE > API SPECIFICATION (BE 페이지 안의 인라인 DB, 데이터 소스 `collection://63b482bd-b23e-82d7-9154-07bd3b99773e`). 고치기 전에 BE 페이지에서 이 DB가 맞는지 확인하고, 다른 DB로 바뀌었거나 휴지통에 있으면 고치지 말고 멈춰서 보고한다
  - 코드·네이밍 컨벤션 원본, ERD: Notion [BE](https://app.notion.com/p/3d4482bdb23e80038885edb637243716)
- 브랜치·커밋·PR은 [docs/development-cycle.md](docs/development-cycle.md)를 따른다
- PR 전에는 [docs/quality-gates.md](docs/quality-gates.md)를 확인한다
- 문서, PR 제목·본문, 사용자에게 하는 답변은 한국어로 쓴다. 코드 식별자와 커밋 type 접두사는 영어 그대로 둔다
- 여러 에이전트에게 작업을 나눌 때는 [docs/workflows/orchestration.md](docs/workflows/orchestration.md)를 따른다

## 작업 시작·완료 형식

작업을 시작하기 전에 아래 항목을 정한다. 기록은 PR 본문에 남긴다.

| 항목 | 내용 |
| --- | --- |
| Goal | 작업이 끝났을 때의 결과 |
| Constraints | 지켜야 할 제약 |
| Done | 완료 조건 |

작업을 마치면 PR 본문 "테스트" 절에 아래 내용을 남긴다.

- 실행한 명령과 결과
- 실행하지 못한 검사와 이유
- 남은 위험

[docs/progress.md](docs/progress.md)는 PR마다 고치지 않는다. 병렬 PR이 같은 파일을 고쳐 매번 충돌이 났기 때문이다(2026-12-22 결정). "다음 작업 순서"가 바뀌거나 운영 장애가 났을 때만 고친다. README와 `docs/domains/`도 API 계약이나 결정이 실제로 바뀐 PR에서만 고친다.

## 개인 작업 폴더

개인 메모, 작업 계획, 실험 코드는 레포 루트의 `.local/`에 둔다. `.local/`은 커밋하지 않는다.

```plain text
.local/
├── notes/       # 개인 메모
├── plans/       # 작업 계획·진행 기록
└── prototypes/  # 실험 코드
```
