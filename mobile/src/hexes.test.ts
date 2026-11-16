import { cellToLatLng, getResolution, isValidCell } from 'h3-js';
import { bboxOf, boundaryOf, cellOf, cellsAround } from './hexes';

const LAT = 45.75372;
const LON = 21.22571;

test('cellOfReturnsResolutionNineCell', () => {
  const cell = cellOf(LAT, LON);
  expect(isValidCell(cell)).toBe(true);
  expect(getResolution(cell)).toBe(9);
});

test('cellsAroundReturns37CellsIncludingTheCentre', () => {
  const centre = cellOf(LAT, LON);
  const cells = cellsAround(centre);
  expect(cells).toHaveLength(37);
  expect(new Set(cells).size).toBe(37);
  expect(cells).toContain(centre);
});

test('boundaryOfReturnsSixLatitudeLongitudePairs', () => {
  const boundary = boundaryOf(cellOf(LAT, LON));
  expect(boundary).toHaveLength(6);
  for (const p of boundary) {
    expect(Object.keys(p).sort()).toEqual(['latitude', 'longitude']);
    expect(p.latitude).toBeCloseTo(LAT, 2);
    expect(p.longitude).toBeCloseTo(LON, 2);
  }
});

test('bboxOfContainsEveryCellCentreInLonLatOrder', () => {
  const cells = cellsAround(cellOf(LAT, LON));
  const [minLon, minLat, maxLon, maxLat] = bboxOf(cells);
  expect(minLon).toBeLessThan(LON);
  expect(maxLon).toBeGreaterThan(LON);
  expect(minLat).toBeLessThan(LAT);
  expect(maxLat).toBeGreaterThan(LAT);
  for (const cell of cells) {
    const [lat, lon] = cellToLatLng(cell);
    expect(lon).toBeGreaterThanOrEqual(minLon);
    expect(lon).toBeLessThanOrEqual(maxLon);
    expect(lat).toBeGreaterThanOrEqual(minLat);
    expect(lat).toBeLessThanOrEqual(maxLat);
  }
});

test('cellOfIsStableInsideOneCell', () => {
  const cell = cellOf(LAT, LON);
  const [cLat, cLon] = cellToLatLng(cell);
  // About 1 m from the centre; a resolution 9 cell has an edge of about 174 m.
  expect(cellOf(cLat + 0.00001, cLon + 0.00001)).toBe(cell);
  expect(cellOf(cLat, cLon)).toBe(cell);
  expect(cellOf(LAT, LON)).toBe(cellOf(LAT, LON));
});
