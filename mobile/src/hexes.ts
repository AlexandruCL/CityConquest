import { cellToBoundary, gridDisk, latLngToCell } from 'h3-js';

export function cellOf(lat: number, lon: number): string {
  return latLngToCell(lat, lon, 9);
}

export function cellsAround(cell: string): string[] {
  return gridDisk(cell, 3);
}

export function boundaryOf(cell: string): { latitude: number; longitude: number }[] {
  return cellToBoundary(cell).map(([latitude, longitude]) => ({ latitude, longitude }));
}

// Box of all cell vertices, so it covers every cell centre.
export function bboxOf(cells: string[]): [number, number, number, number] {
  let minLon = Infinity, minLat = Infinity, maxLon = -Infinity, maxLat = -Infinity;
  for (const cell of cells) {
    for (const { latitude, longitude } of boundaryOf(cell)) {
      minLon = Math.min(minLon, longitude);
      minLat = Math.min(minLat, latitude);
      maxLon = Math.max(maxLon, longitude);
      maxLat = Math.max(maxLat, latitude);
    }
  }
  return [minLon, minLat, maxLon, maxLat];
}
