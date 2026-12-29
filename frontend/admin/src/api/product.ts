import { del, get, post, put } from './request'
import type {
  CategoryNode,
  DistributeResultVO,
  PageResult,
  ProductDetailVO,
  ProdProduct,
  ProdSku,
  StoreProductVO
} from '@/types'

// ===== 门店商品 =====
export function listStoreProducts(
  storeId: number,
  params?: { keyword?: string; categoryId?: number; status?: number }
) {
  return get<StoreProductVO[]>(`/product/stores/${storeId}/products`, params)
}

export function createStoreProduct(storeId: number, data: Record<string, unknown>) {
  return post<StoreProductVO>(`/product/stores/${storeId}/products`, data)
}

export function updateStorePrice(
  storeId: number,
  productId: number,
  data: { salePrice: number | string; override: boolean }
) {
  return put<StoreProductVO>(`/product/stores/${storeId}/products/${productId}/price`, data)
}

export function updateStoreVariant(storeId: number, productId: number, data: {
  skuId: number; stock: number | null; price: number | null; previousStock: number | null
}) {
  return put<boolean>(`/product/stores/${storeId}/products/${productId}/variant`, data)
}

export function updateStoreProductStatus(storeId: number, productId: number, status: number) {
  return put<StoreProductVO>(`/product/stores/${storeId}/products/${productId}/status`, { status })
}

/** 后端签名为 PUT /product/stores/{storeId}/stock?productId=&skuId=，请求体 { stock } */
export function setStoreStock(storeId: number, productId: number, stock: number, skuId?: number) {
  return put<{ storeId: number; productId: number; skuId?: number; stock: number }>(
    `/product/stores/${storeId}/stock`,
    { stock },
    { silent: true, params: skuId ? { productId, skuId } : { productId } }
  )
}

// ===== 连锁商品 =====
export function pageProducts(params: {
  pageNum?: number
  pageSize?: number
  keyword?: string
  categoryId?: number
  status?: number
  source?: string
}) {
  return get<PageResult<ProdProduct>>('/product/products', params)
}

export function getProduct(id: number) {
  return get<ProductDetailVO>(`/product/products/${id}`)
}

export function createProduct(data: Record<string, unknown>) {
  return post<ProductDetailVO>('/product/products', data)
}

export function updateProduct(id: number, data: Record<string, unknown>) {
  return put<ProductDetailVO>(`/product/products/${id}`, data)
}

export function updateProductStatus(id: number, status: number) {
  return put<ProdProduct>(`/product/products/${id}/status`, { status })
}

export function distributeProduct(id: number, storeIds: number[]) {
  return post<DistributeResultVO>(`/product/products/${id}/distribute`, { storeIds })
}

export function listSkus(productId: number) {
  return get<ProdSku[]>(`/product/products/${productId}/skus`)
}

export function addSku(productId: number, data: { name: string; price: number | string; status?: number; sort?: number }) {
  return post<ProdSku>(`/product/products/${productId}/skus`, data)
}

export function updateSku(
  productId: number,
  skuId: number,
  data: { name?: string; price?: number | string; status?: number; sort?: number }
) {
  return put<ProdSku>(`/product/products/${productId}/skus/${skuId}`, data)
}

// ===== 分类 =====
export function categoryTree() {
  return get<CategoryNode[]>('/product/categories')
}

export function createCategory(data: { parentId: number; name: string; sort?: number; status?: number }) {
  return post<CategoryNode>('/product/categories', data)
}

export function updateCategory(id: number, data: Record<string, unknown>) {
  return put<CategoryNode>(`/product/categories/${id}`, data)
}

export function deleteCategory(id: number) {
  return del<boolean>(`/product/categories/${id}`)
}
