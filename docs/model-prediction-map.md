# 지도용 건물·예측 그늘 API

2026-12-16. `POST /api/v1/routes/predictions/map`은 기존 경로 검색에 사용하는 **동일한 파일 스냅샷의 공공 3D 건물 모델·DEM**으로 지도 표시 데이터를 만든다. 공급자 실시간 호출이나 DB 추가 적재는 없다. 로컬 파일과 pinned S3 데이터 모두 기존 `scene.json`을 재사용한다. 기존 경로 응답 필드는 유지하고 모델 경로 응답에 `solarReference`만 추가했다.

2026-12-17: [다지역 카탈로그](prediction-regions.md)를 추가했다. 지도 요청의 선택 쿼리 파라미터 `areaId`는 경로 응답의 areaId를 사용한다. 응답 최상위에도 areaId를 추가했으며, 생략하면 bounds를 포함하는 지역을 자동 선택한다. 기존 단일 장면과 JSON 필드는 유지한다.

건물은 WGS84 MultiPolygon, 지면의 그늘은 **셀 중심 판정으로 근사한 Polygon**이다. 실제 관측 그늘이나 정밀 그림자 경계가 아니다. `quality=EXPERIMENTAL_PARTIAL_MODEL`, `physicalShadeCoverage=null`을 유지한다.

## 요청

먼저 `GET /api/v1/routes/predictions/coverage`에서 지원 범위와 데이터 버전을 읽는다. 지도 viewport와 coverage bounds의 교집합을 요청한다. 빈 교집합이면 요청하지 않는다. 서버가 범위 밖 요청을 자동 확장·잘라내지는 않는다.

```json
{
  "bounds": {"west": 127.0365, "south": 37.5435, "east": 127.0395, "north": 37.5465},
  "departureAt": "2026-10-28T11:00:00+09:00"
}
```

| 필드 | 계약 |
| --- | --- |
| `bounds` | 필수. west/south/east/north 숫자, WGS84. 서 < 동, 남 < 북. coverage 내부여야 함 |
| `departureAt` | 오프셋 포함 ISO 8601. 생략하면 서버 현재 시각. 태양 고도 5° 이상, 계산 지원 연도 2000~2100 |
| `cellSizeMeters` | 선택, 1~50m. 생략 시 최소 2m에서 자동 조정. 행×열 최대 16,384셀. 명시한 해상도가 한도를 초과하면 400 |
| `predictionDataVersion` | 선택. 경로/coverage 응답 값을 그대로 전달. 현재 장면과 다르면 409. 빈 문자열 불가 |
| `solarReference` | 선택, `{longitude,latitude}`. 지원 범위 내부. 생략 시 요청 bounds 중심에서 태양 계산 |

서울숲 전체 coverage도 **해상도 생략 시** 요청 가능하다. 지도를 확대하면 작은 viewport로 다시 요청해 더 촘촘한 표시를 받는다. 한 번에 수 km²를 1m 격자로 요청하는 방식은 지원하지 않는다.

경로를 표시 중이면 모델 경로 검색 응답에서 다음 값을 복사한다.

```text
map.departureAt           ← route.evaluatedAt
map.predictionDataVersion ← route.predictionDataVersion
map.solarReference        ← route.solarReference
```

경로 계산의 태양 기준은 **fastest 기준 경로의 bbox 중심**이다. shade 경로 자체의 중심이나 viewport 중심을 앱에서 재계산하지 않는다. 같은 세 값을 보내면 태양·모델이 일치한다. 지도는 거친 셀 근사, 경로는 최대 0.5m 중점 샘플이므로 색상 경계까지 동일하다는 뜻은 아니다. 길 위의 정확한 표시에는 기존 `routes[].shadeSegments`를 쓴다.

## 응답

모든 GeoJSON 좌표는 `[longitude, latitude]`, SRID 4326이다. 건물·그늘은 별도 FeatureCollection이므로 Mapbox의 서로 다른 GeoJSON source에 그대로 넣을 수 있다. 저장된 서울숲 자료로 서버 실행 없이 계산한 [전체 요청 예시](examples/model-prediction-map-request.json)와 [전체 응답 예시](examples/model-prediction-map-response.json)를 제공한다. 임의로 만든 수치가 아니며, HTTP 캡처와는 구분한다.

사용 가능한 건물은 `geometry.type: "MultiPolygon"`, 그늘은 `geometry.type: "Polygon"`이고 닫힌 좌표 링이 들어간다. 원본 모델이 면적 없는 링·자기 교차 등 지도 표시 검증을 통과하지 못하면 건물 feature의 `geometry: null`, `properties.geometryStatus: "UNSUPPORTED_MODEL_FOOTPRINT"`로 구분한다. 정상 도형의 geometryStatus는 `AVAILABLE`이다. 그늘 properties는 `{row,fromColumn,toColumnExclusive,state:"MODEL_BASED_SHADE"}`이다. 결과가 없으면 해당 FeatureCollection의 `features: []`이며 빈 geometry 배열을 가진 feature를 만들지 않는다.

| 응답 필드 | 의미 |
| --- | --- |
| `bounds` | 요청 범위 `[west,south,east,north]`. 격자가 덮는 정확한 범위 |
| `evaluatedAt`, `predictionDataVersion` | 계산 기준 UTC 시각과 장면 버전 |
| `solarReference`, `sunAltitudeDegrees`, `sunAzimuthDegrees` | 실제 사용한 태양 기준점·고도·진북 기준 시계방향 방위각 |
| `modelVersion` | 경로와 공유하는 광선/기둥/DEM 모델 버전 |
| `mapModelVersion` | `public-3d-ground-shadow-grid-v1`: 지도 셀 중심·행별 병합 계약 버전 |
| `buildings.features[]` | bbox가 요청 범위와 겹치는 전체 건물 도형. 자르지 않으므로 일부 좌표가 bounds 밖일 수 있음 |
| `buildings.features[].properties` | 모델 높이와 DEM 기반 기단 표고(m), 높이·기단 출처. 실측/건축물대장 높이를 뜻하지 않음 |
| `shadows.features[]` | 그늘로 판정된 연속 셀을 **같은 행 안에서만** 합친 직사각형 Polygon. 지도 bounds 내부. 건물 내부 셀 제외 |
| `grid.columns`, `grid.rows` | 격자 열·행 수. 행 0은 남쪽, 열 0은 서쪽 |
| `grid.targetCellSizeMeters` | 자동 또는 명시한 목표 셀 크기 |
| `grid.columnWidthMeters`, `grid.rowHeightMeters` | bounds를 정확히 덮도록 나눈 실제 셀 크기의 근사 미터 값 |
| `grid.sampledCellCount` | 전체 셀 수 = columns×rows. 건물 내부 중심도 포함 |
| `grid.shadedCellCount`, `grid.buildingCellCount` | 그늘/건물 내부로 판정한 중심 수. 나머지는 포함 모델 기준 햇빛 셀 |
| `grid.sampling`, `grid.rowOrder` | `CELL_CENTER`, `SOUTH_TO_NORTH` |
| `buildingModelCount`, `omittedBuildingModelCount` | 전체 로드 모델 수와 원본 장면에서 누락 처리한 모델 수. viewport 건물 수는 features 길이 |
| `unrenderableBuildingModelCount` | viewport 후보 중 geometry=null인 모델 수. 모델 자체를 누락한 수와 다름 |
| `sceneBufferMetersApprox`, `projectionMaxErrorMeters` | 원본 버퍼·국소 투영 검증 오차 |
| `quality`, `physicalShadeCoverage`, `attribution`, `limitations` | 예측 구분, 실제 커버리지 미검증 null, 출처·모델 한계 |

건물은 외곽 반시계·홀 시계 방향을 맞춘 MultiPolygon으로 제공하고 홀을 보존한다. footprint bbox 선택은 보수적이라 도형 자체가 viewport에 닿지 않는 후보가 포함될 수 있다. 그늘 계산에는 **viewport 밖을 포함한 전체 로드 건물**이 참여한다. 먼 건물이 viewport에 드리운 그늘을 빠뜨리지 않기 위해서다.

표시 도형에서는 인접한 동일 좌표의 중복만 제거하고 최종 WGS84 좌표를 국소 미터 평면으로 옮겨 퇴화·자기 교차·홀/복수 Polygon 관계를 확인한다. 링 2,048점 초과와 멤버 간 접촉도 보수적으로 표시 불가로 분류한다. 원본을 임의 복구하거나 높이·경로 계산을 바꾸지 않는다. 표시 불가 모델도 기존 광선 계산의 caster와 건물 내부 셀 판정에는 남는다. `geometry=null`은 해당 건물의 그늘이 없다는 뜻이 아니며, 앱은 건물 source에서 null geometry를 건너뛴다. `UNSUPPORTED_FOOTPRINT_GEOMETRY_IS_NULL_CASTERS_RETAINED`로 이 한계를 응답에 명시한다.

DEM은 받는 지면의 높이를 정한다. 모델 기둥의 상단보다 높은 지면에 평지 가정의 그늘을 그리지 않는다. 나무·구름·실제 지형의 자체 차폐, 누락 건물, 모델 형상의 오차는 기존 장면의 한계를 따른다. 출력 그늘 셀의 면적 비율을 보행 경로의 `modeledShadeRatio`로 사용하지 않는다.

`baseElevationMeters`는 모델 DEM의 표고다. Mapbox extrusion의 지면 상대 base에 이 값을 그대로 넣지 않는다. 초기 연결은 건물 2D footprint와 예측 그늘 fill을 사용하고, 3D 표현은 지도 terrain의 기준면·고도 단위까지 맞춘다.

## Flutter 연결 순서

1. coverage를 읽고 지도 viewport의 교집합을 계산한다.
2. 경로가 있으면 그 응답의 시각·버전·solarReference를 사용한다. 자유 지도 모드에서는 선택 시각을 고정해 전달한다.
3. 카메라 이동 완료 후 요청한다. 빠른 이동 중 이전 요청은 취소하고, 오래된 응답이 새 시각·viewport 결과를 덮지 않게 요청 순서를 확인한다.
4. `shadows`는 지면 fill, `buildings`는 별도 footprint source로 표시한다. 경로선과 shadeSegments는 그 위에 표시한다. Mapbox 자체의 3D 건물·castShadows는 다른 데이터이므로 서버 예측과 같은 결과로 표시하지 않는다.
5. 지도에 예측 구분과 `attribution`을 표시한다. 409이면 경로·지도 장면을 함께 갱신하고, 422 시각 오류면 기존 그늘 레이어를 비워 오래된 그늘이 남지 않게 한다.

## 오류·자원 제한

모든 실패는 기존 최상위 `code`, `requestId` JSON이다. 성공은 `Cache-Control: no-store`이며, 건물·그늘 결과는 하나의 장면에서 함께 반환한다. 일부만 계산하고 200으로 숨기지 않는다.

| HTTP | code | 조건 |
| --- | --- | --- |
| 400 | `INVALID_REQUEST` | JSON/날짜 형식·필수값 오류 |
| 400 | `INVALID_MAP_QUERY` | 뒤집힌 bounds, 잘못된 해상도, 16,384셀 초과, 빈/과도한 버전 값 |
| 409 | `PREDICTION_VERSION_MISMATCH` | 요청 장면 버전과 현재 장면 불일치 |
| 422 | `OUTSIDE_SUPPORTED_AREA` | bounds 또는 태양 기준점이 지원 범위 밖 |
| 422 | `SHADE_TIME_UNSUPPORTED` | 야간/고도 5° 미만 또는 계산 지원 연도 밖 |
| 429 | `TOO_MANY_REQUESTS` | 경로 검색과 공유하는 프로세스 요청 한도. Retry-After 제공 |
| 503 | `ROUTE_SEARCH_BUSY` | 공유 동시 계산 한도. Retry-After 제공 |
| 503 | `PREDICTION_DATA_UNAVAILABLE` | 장면 미설정 또는 필요한 지면 DEM 누락 |
| 503 | `MAP_DATA_LIMIT_EXCEEDED` | 3초 계산 예산 또는 출력 건물 좌표 250,000점 한도 초과 |
| 500 | `INTERNAL_SERVER_ERROR` | 예상하지 못한 오류 |

건물 feature id는 모델의 원본 식별자를 유지한다. 그늘 feature id는 해당 응답의 격자 위치이며 viewport/해상도 변경 뒤 영속 ID로 사용하지 않는다. 기본 요청 한도는 기존 설정(초당 4건, burst 4, 동시 2건)을 공유한다.

## 서버 실행 없는 검증

```powershell
# Java 21 환경. Docker, Spring 서버, 외부 공급자 없이 실행한다.
.\gradlew.bat test --tests 'com.igilro.server.route.domain.*' --tests 'com.igilro.server.route.application.*' --tests 'com.igilro.server.route.api.*' --tests 'com.igilro.server.route.infrastructure.prediction.*' --tests 'com.igilro.server.architecture.ArchitectureTest' bootJar

# 저장된 실제 서울숲 scene.json/roads.osm이 있을 때만 별도 수행.
$env:IGILRO_LOCAL_MAP_SCENE=(Resolve-Path 'data/public-buildings/seoul-forest-navigation-20261028/scene/scene.json').Path
.\gradlew.bat test --tests 'com.igilro.server.route.infrastructure.prediction.LocalModelMapVerificationTest' --rerun-tasks
Remove-Item Env:IGILRO_LOCAL_MAP_SCENE
```

단위·MockMvc 검증은 외부 건물 자료 없이 합성 fixture를 사용한다. 파일 검증은 환경 변수가 없으면 건너뛴다. 파일 검증은 전체 coverage와 확대 viewport, fastest/shade 경로, 최대 40개 그늘 셀 중심과 기존 경로 샘플의 일치를 확인한다. 결과는 `build/reports/model-map-local/summary.json`, `full-map-response.json`에 저장된다. HTTP 실통신/DB 검증은 이 작업에 포함하지 않는다.

2026-12-16 검증 결과:

| 항목 | 결과 |
| --- | --- |
| 단위·MockMvc·원본 파일·계층 규칙·초기화 회귀 테스트 | 154개 통과, 실패·건너뜀 0개. bootJar 성공 |
| 장면 버전 | `model-scene-v2-e3ca9834755d21b65813c101a53d39de035fe28d879462bb1d7158431a4cc908` |
| 계산 시각 | `2026-10-28T02:00:00Z` |
| 전체 범위 지도 | 118×121셀, 목표 12m, 확대 viewport는 목표 3m |
| viewport 후보 모델 | 1,739개. 표시 가능한 건물 도형 833개, 표시 불가 906개는 geometry=null |
| 표시 불가 분류 | 원본 WGS84가 이미 유효하지 않은 462개, 미세 모델 형상·변환 반올림·보수적 위상 검증 등 444개. 실제 건물 수와 모델 파트 수는 구분 |
| 그늘 | 1,846개 셀, 행별 병합 Polygon 862개 |
| 계산 시간·JSON 크기 | 로컬 파일 계산 약 265ms, 공백 없는 응답 약 1.28MB. HTTP·단말 렌더링 시간은 별도 |
| 경로 계산 대조 | 그늘 셀 중심 40곳이 기존 경로 샘플과 모두 일치 |
| 기존 경로 결과 | fastest 31.1378%, shade 54.6008% 유지 |
| 독립 도형 검사 | Shapely로 반환된 건물 833개·그늘 862개 검사, 유효하지 않은 geometry 0개 |

표시 불가 모델을 숨겨 전체 건물을 확보했다고 해석하지 않는다. 다음 데이터 작업은 해당 원본 모델 파트의 footprint 정제·공공 건물 형상 대조이며, 그 전에 건물 지도 표시가 완전하다고 보장하지 않는다.
