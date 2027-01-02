import { post } from '@/api/request'
import { triage, type Area, type Decision } from './dialogue'

export function routeQuestion(area: Area, text: string, previous?: string) {
  return triage({ area, text, previous }, body =>
    post<Decision>('/insight/ai/intent', body, { timeout: 20000, silent: true }))
}
