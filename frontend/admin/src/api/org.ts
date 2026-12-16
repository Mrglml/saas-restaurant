import { get } from './request'
import type { BrandVO, StoreVO } from '@/types'

export function listStores(params?: { brandId?: number; keyword?: string }) {
  return get<StoreVO[]>('/org/stores', params)
}

export function getStore(id: number) {
  return get<StoreVO>(`/org/stores/${id}`)
}

export function listBrands() {
  return get<BrandVO[]>('/org/brands')
}
