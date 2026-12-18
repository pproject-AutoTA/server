# AutoTA Server

Python 코드 과제 자동 채점 서비스 AutoTA의 서버 저장소입니다. 학생이 웹에서 코드를 제출하면 격리된 컨테이너에서 실행해 판정하고, 교수가 검토한 뒤 점수를 공개합니다.

웹(React)은 [pproject-AutoTA/FE](https://github.com/pproject-AutoTA/FE) 저장소에 있습니다.

## 주요 기능

- **자동 채점**: 제출마다 새 컨테이너를 띄워 실행하고 AC, WA, TLE, MLE, RE로 판정
- **채점 방식 선택**: 표준 입출력 비교 또는 pytest 테스트 함수
- **제출 전 코드 실행**: 공개 테스트케이스로 미리 실행해 출력과 오류 확인
- **교수 검토**: 테스트케이스 공개 여부 설정, 점수 조정, 점수 공개 (즉시 또는 예약)
- **응시 제한**: 붙여넣기 차단, 전체 화면 이탈 기록, 풀이 과정 기록과 의심 표시
- **학습 범위 검사기**: 금지한 함수와 문법을 쓴 줄을 찾는 검사기 (core-api 연결 전)

## 기술 스택

![Java](https://img.shields.io/badge/Java-21-007396?style=flat-square&logo=openjdk&logoColor=white)
![Spring Boot](https://img.shields.io/badge/Spring_Boot-6DB33F?style=flat-square&logo=springboot&logoColor=white)
![Python](https://img.shields.io/badge/Python-3.12-3776AB?style=flat-square&logo=python&logoColor=white)
![pytest](https://img.shields.io/badge/pytest-0A9EDC?style=flat-square&logo=pytest&logoColor=white)

![RabbitMQ](https://img.shields.io/badge/RabbitMQ-4.3-FF6600?style=flat-square&logo=rabbitmq&logoColor=white)
![PostgreSQL](https://img.shields.io/badge/PostgreSQL-17-4169E1?style=flat-square&logo=postgresql&logoColor=white)
![Supabase](https://img.shields.io/badge/Supabase-3FCF8E?style=flat-square&logo=supabase&logoColor=white)

![Docker](https://img.shields.io/badge/Docker-2496ED?style=flat-square&logo=docker&logoColor=white)
![Kubernetes](https://img.shields.io/badge/Kubernetes-AKS-326CE5?style=flat-square&logo=kubernetes&logoColor=white)
![Terraform](https://img.shields.io/badge/Terraform-844FBA?style=flat-square&logo=terraform&logoColor=white)
![GitHub Actions](https://img.shields.io/badge/GitHub_Actions-2088FF?style=flat-square&logo=githubactions&logoColor=white)
![Caddy](https://img.shields.io/badge/Caddy-1F88C0?style=flat-square&logo=caddy&logoColor=white)

## 시스템 구조

![시스템 구조](docs/images/architecture.png)

서비스끼리는 RabbitMQ 큐 메시지로만 통신합니다. core-api가 제출을 저장하고 큐에 넣으면, judge-worker가 꺼내 제출 한 건마다 채점 컨테이너(K8s Job)를 하나 띄웁니다. 자세한 내용은 [docs/architecture.md](docs/architecture.md)에 있습니다.

## 폴더 구조

| 폴더 | 내용 |
| --- | --- |
| `core-api/` | API 서버 (Spring Boot) |
| `judge-worker/` | 채점 큐 소비, 채점 컨테이너 실행 (Spring Boot) |
| `judge-image/` | 학생 코드를 실행하는 컨테이너 이미지 (Python) |
| `lint-worker/` | 학습 범위 검사기 (Python) |
| `contracts/` | 큐 메시지 스키마 |
| `sql/` | DB 스키마, seed |
| `infra/` `deploy/` | Terraform, EC2 RabbitMQ compose, K8s 매니페스트 |

## 로컬 실행

Docker가 필요합니다.

```bash
cp .env.example .env        # DB, RabbitMQ 계정 값을 채운다
docker compose up -d --build
```

API 서버는 `http://localhost:8080`에서 뜹니다. 서비스를 따로 띄우는 방법은 `judge-worker/`, `judge-image/`, `lint-worker/`의 README에 있습니다.

## 문서

- [아키텍처](docs/architecture.md)
- [ERD](docs/erd.md)
- [결정 기록 (ADR)](docs/adr/)
- [큐 메시지 계약](contracts/README.md)
- [Git 컨벤션](docs/conventions/git-convention.md)
