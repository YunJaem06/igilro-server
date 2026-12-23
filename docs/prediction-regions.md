# 서울숲·성수 연결 지역과 다지역 모델 예측

2026-12-17. 기존 모델 경로·건물/그늘 지도 API에 지역 선택을 추가한다. 인접한 서울숲·성수동은 **한 지역의 원본 보행 그래프**로 준비하고, 떨어진 지역은 별도 장면으로 등록한다. 기존 경로 geometry·shadeSegments·guidance·snapping·거리/시간 필드는 유지한다.

## 확장 범위

첫 연결 지역 ID는 `seoul-forest-seongsu`, 이름은 `서울숲·뚝섬·성수 연결 지역`이다. bounds는 `[127.0305,37.5385,127.0665,37.5565]`로, 서울숲과 뚝섬역·성수역 주변을 포함하는 약 3.2×2.0km 범위다. 행정동 전체를 확보했다는 뜻은 아니다.

보행로는 로컬 Geofabrik 한국 원본 `south-korea-261025.osm.pbf`에서 추출한다. 원본 노드 ID·방향·통행 허용 태그를 보존하며, 지상 후보만 추출한 뒤 주요 연결 성분을 사용한다. 가까운 좌표를 임의로 이어 붙이지 않는다. 2026-10-25 자료이므로 현재 공사·출입 통제의 실시간 반영을 보장하지 않는다. 건물은 기존 VWorld 모델 높이·DEM 자료를 사용하며 ACTUAL 높이로 변환하지 않는다.

## 앱 계약

| API | 지역 선택 |
| --- | --- |
| `GET /api/v1/routes/predictions/regions` | 지원 지역 목록과 기본 지역. 전체 장면을 메모리에 읽지 않음 |
| `GET /api/v1/routes/predictions/coverage?areaId=seoul-forest-seongsu` | 선택 지역의 실제 보행망. 생략 시 기본 지역 |
| `POST /api/v1/routes/predictions/search?areaId=seoul-forest-seongsu` | 선택 지역에서 검색. 생략하면 출발·도착 좌표로 지역 자동 선택 |
| `POST /api/v1/routes/predictions/map?areaId=seoul-forest-seongsu` | 선택 지역의 건물/그늘 지도. 생략하면 bounds를 포함하는 지역 자동 선택 |

`areaId`는 쿼리 파라미터이며 기존 요청 JSON은 그대로 사용한다. 경로·지도 응답 최상위에 `areaId`를 추가한다. 기존 단일 장면 설정도 같은 API를 사용할 수 있다. 일반 `/api/v1/routes/search`와 직접 높이 DB의 지원 지역은 이 변경으로 교체하지 않는다.

지역 목록:

```json
{
  "defaultRegionId": "seoul-forest-seongsu",
  "regions": [{
    "areaId": "seoul-forest-seongsu",
    "name": "서울숲·뚝섬·성수 연결 지역",
    "bounds": [127.0305,37.5385,127.0665,37.5565],
    "predictionDataVersion": "model-scene-v2-<sha256>"
  }]
}
```

자동 선택은 모든 요청 좌표를 포함하는 지역 중 기본 지역을 우선하고, 없으면 가장 작은 bounds, 면적이 같으면 areaId 사전 순서로 결정한다. 따라서 기본 확장 지역과 이전 서울숲 장면이 겹쳐도 기본 확장 지역을 사용한다. 이전 장면을 재현할 때만 해당 areaId를 명시한다.

출발·도착이 각각 서로 다른 독립 지역에만 속하면 `422 OUTSIDE_SUPPORTED_AREA`다. 실제 연결 경로가 필요하면 두 지점을 포함하는 하나의 연결 지역 그래프를 준비해야 한다. 알 수 없는 areaId는 `404 PREDICTION_REGION_NOT_FOUND`와 기존 공통 requestId JSON을 반환한다. 지역은 맞지만 실제 길이 끊기면 기존 `404 ROUTE_NOT_FOUND`다.

지도 요청에는 경로 응답의 `areaId`를 쿼리 파라미터로, `evaluatedAt`, `predictionDataVersion`, `solarReference`를 기존 지도 JSON 필드로 전달한다. 서로 다른 지역·시각의 그늘이 겹쳐 남지 않도록 source를 교체한다. 자세한 도형·해상도·null geometry 계약은 [지도 API](model-prediction-map.md)를 따른다.

## 지역별 지연 로딩

서버는 작은 카탈로그의 지역·bounds·파일 해시를 읽고, 실제 검색·coverage·지도 요청에서 선택된 지역만 로드한다. 장면 캐시는 LRU이며 기본 두 지역, 설정 범위는 1~4개다. 계산 중인 요청은 자신이 얻은 불변 스냅샷을 유지하므로 캐시에서 제거되어도 중간 결과가 다른 버전으로 바뀌지 않는다. 로딩은 캐시별 동기화하고 기존 요청/동시 계산 한도를 공유한다.

이는 **지역 단위 로딩**이다. 한 지역 내부의 건물·DEM을 세부 지도 타일별로 디스크에서 읽는 구조는 아니다. 전국을 하나의 장면으로 읽지 않고 독립된 연결 지역을 추가하는 확장 기반이며, 서울 전체를 위한 세부 타일·장거리 경로 연결은 다음 구조 확장 범위다.

기존 v1/v2 장면은 32MB·0.02도·DEM 512개·모델 8,000개 한도를 유지한다. 명시적 v3 `scope=CONNECTED_REGION`은 96MB·축별 0.05도·DEM 2,048개·모델 24,000개·정점 300만 개·보행 노드 60,000개·간선 100,000개로 제한한다. 지도 셀 수·경로 샘플 수·실행 시간 한도는 그대로다. 요청 범위에 따라 결과가 없거나 한도를 초과할 수 있으며 일부만 계산한 성공 응답으로 대체하지 않는다.

## 설정·재현

로컬 `.env`에서 아래 세 방식 중 하나만 사용한다. 키와 원본 자료는 계속 Git에서 제외한다.

```dotenv
SHADE_PREDICTION_FILE=
SHADE_PREDICTION_MANIFEST=data/public-buildings/prediction-regions-20261217.json
SHADE_PREDICTION_MAX_CACHED_REGIONS=2
```

카탈로그와 단일 FILE, pinned S3 데이터 설정을 함께 지정하면 기동을 거부한다. 기존 pinned S3 릴리스 형식은 단일 장면 전용으로 유지하며 이번 로컬 다지역 카탈로그를 그대로 업로드하는 방식은 지원하지 않는다. 다지역 배포에서는 먼저 카탈로그·장면·각 roads.osm을 동일 볼륨에 배치하는 방식으로 설정한다.

카탈로그는 schemaVersion 1, kind `PUBLIC_3D_MODEL_REGION_CATALOG`, defaultRegionId, regions 배열이다. 각 항목은 areaId/name/bounds/sceneFile/sha256을 갖는다. sceneFile은 카탈로그 디렉터리 내부의 상대 경로이며 외부 경로·중복 지역·중복 장면·잘못된 해시를 거부한다. 로딩 때도 해시와 장면 내부의 지역 ID·bounds·이름을 확인한다. 실패하면 해당 요청은 `503 PREDICTION_DATA_UNAVAILABLE`로 종료하며 다른 지역으로 대체하지 않는다.

```powershell
# 1. 저장된 원본에서 보행 후보 추출. 새 출력 경로를 사용한다.
python scripts/prepare-osm.py --pbf data/osm/south-korea-261025.osm.pbf --output data/osm/seoul-forest-seongsu-20261217.osm --bbox 127.0305 37.5385 127.0665 37.5565 --source https://download.geofabrik.de/asia/south-korea-261025.osm.pbf

# 2. 대상 범위의 공공 건물/DEM만 수집. 기존 캐시 재사용, --offline으로 재현 가능.
python scripts/prepare-model-prediction.py --regional --bounds 127.0305 37.5385 127.0665 37.5565 --area-id seoul-forest-seongsu --area-name '서울숲·뚝섬·성수 연결 지역' --roads data/osm/seoul-forest-seongsu-20261217.osm --cache data/public-buildings/public-spatial-pilot-20261027/responses --output data/public-buildings/seoul-forest-seongsu-20261217/scene

# 3. 카탈로그 게시. 기존 카탈로그를 덮어쓰지 않는다.
python scripts/prepare-prediction-regions.py --scene data/public-buildings/seoul-forest-seongsu-20261217/scene/scene.json --scene data/public-buildings/seoul-forest-navigation-20261028/scene/scene.json --default-region seoul-forest-seongsu --output data/public-buildings/prediction-regions-20261217.json
```

지역 추가는 새 장면을 카탈로그 디렉터리 아래에 준비하고 위 도구의 `--scene`에 추가한 뒤 새 카탈로그를 배포하는 방식이다. 카탈로그 변경은 재시작 시 반영한다. Docker/DB 초기화 작업은 이 데이터 준비에 필요하지 않다.

## 실제 파일 검증 결과

2026-12-17에 Docker·Spring 서버·DB 없이 저장된 원본과 use case를 직접 실행했다. 지역 장면 준비는 캐시만 사용하는 `--offline`에서 외부 요청 0건으로 재현했다. 원본 수집 단계의 외부 요청과 HTTP 서버 검증은 구분한다.

| 항목 | 결과 |
| --- | --- |
| 장면 | v3, 32,862,826 bytes, 건물 모델 14,308개, 높이 누락 등으로 제외한 모델 16개, DEM 703개 |
| 보행망 | 연결 노드 2,339개·간선 2,769개·약연결 성분 1개. 원본 51개 성분 중 2,621개 단절 노드 제외 |
| 출발 | 원본 보행망 좌표 `(127.0373961,37.5445572)` — 서울숲 내부 |
| 도착 | 원본 보행망 좌표 `(127.0553223,37.5446577)` — 성수역 인근. 역 기준 마커에서 노드까지 약 51m이며 역 건물 내부를 경로로 꾸미지 않음 |
| 계산 시각 | `2026-10-28T02:00:00Z` / 한국 시각 11시 |
| fastest | 약 2,680.1m · API 기준 1,915초 · 모델 예측 그늘 44.4743% · 구간 42개 |
| shade | 약 3,291.2m · API 기준 2,351초 · 모델 예측 그늘 67.3809% · 구간 66개 |
| 추가 시간 | 436초. 같은 스냅의 fastest 대비 30% 이내이며 예측 햇빛 노출 시간도 감소 |
| 양방향 | fastest/shade 4건 성공, 모든 traversal이 원본 보행 간선에 있음 |
| 성수 지도 | 모델 후보 68개·그늘 Polygon 499개. 표시 가능 건물 33개, 나머지는 기존 null geometry 계약으로 구분 |
| 전체 범위 지도 | 자동 목표 25m · 10,287셀로 계산 성공 |
| 독립 도형 검사 | 성수 응답의 건물·그늘을 Shapely로 검사, 유효하지 않은 반환 geometry 0개 |
| 테스트 | 서버 단위/API/계층/적재 회귀 143개 통과, 선택적 실제 파일 테스트 2개 별도 실행·통과, Python 70개 통과, bootJar 성공 |

기존 서울숲 장면의 fastest 31.1378% / shade 54.6008% 결과도 별도 실제 파일 테스트로 유지됨을 확인했다. 새 지역의 그늘은 공공 모델 기반 예측이며, 지상 보행 구조의 실측 검증·나무·구름·누락 모델 등 기존 한계는 유지한다. bounds 안의 모든 핀이 보행망 50m 이내이거나 모든 길이 연결된다는 뜻은 아니다.

[전체 검증 수치](examples/prediction-regions-verification-summary.json), [지역 목록 응답](examples/prediction-regions-response.json), [경로 요청](examples/seoul-forest-seongsu-route-request.json), [shade 성공 응답](examples/seoul-forest-seongsu-shade-response.json), [성수 지도 요청](examples/seongsu-map-request.json)을 제공한다. 모두 서버 없이 계산한 파일 기반 예시다. 경로·지도 요청에는 `?areaId=seoul-forest-seongsu`를 붙인다.

재현 명령:

```powershell
$env:IGILRO_LOCAL_REGION_MANIFEST=(Resolve-Path 'data/public-buildings/prediction-regions-20261217.json').Path
$env:IGILRO_LOCAL_MAP_SCENE=(Resolve-Path 'data/public-buildings/seoul-forest-navigation-20261028/scene/scene.json').Path
.\gradlew.bat test --tests 'com.igilro.server.route.infrastructure.prediction.LocalRegionalPredictionVerificationTest' --tests 'com.igilro.server.route.infrastructure.prediction.LocalModelMapVerificationTest' --rerun-tasks
Remove-Item Env:IGILRO_LOCAL_REGION_MANIFEST
Remove-Item Env:IGILRO_LOCAL_MAP_SCENE
```

Gradle은 외부 장면 파일·환경 변수의 변경을 테스트 입력으로 자동 추적하지 않으므로 실제 파일 재검증에는 `--rerun-tasks`를 사용한다. 결과는 `build/reports/prediction-regions/`에 생성된다. 환경 변수가 없으면 이 두 파일 검증은 의도적으로 건너뛰고 합성 자료를 쓰는 단위/API 테스트는 그대로 실행한다. Windows에서 osmium 테스트의 native writer가 한글 임시 경로를 열지 못하면 ASCII 임시 폴더를 TEMP/TMP로 지정한다.
