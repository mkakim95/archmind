import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'

import StatusBadge from '@/components/StatusBadge.vue'

describe('StatusBadge', () => {
  it.each(['PENDING', 'EMBEDDING_PENDING'])(
    'animates the %s status as pending work',
    (status) => {
      const wrapper = mount(StatusBadge, { props: { status } })

      expect(wrapper.classes()).toContain('status-badge--pending')
    },
  )
})
