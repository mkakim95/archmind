import { createRouter, createWebHashHistory } from 'vue-router'

import { safeRedirect } from '@/auth/redirect'
import { authenticated, ensureSession, session } from '@/auth/session'

const router = createRouter({
  history: createWebHashHistory(),
  routes: [
    {
      path: '/',
      redirect: '/chat',
    },
    {
      path: '/login',
      name: 'login',
      component: () => import('../views/LoginView.vue'),
      meta: { public: true },
    },
    {
      path: '/chat/:sessionId?',
      props: true,
      name: 'chat',
      component: () => import('../views/ChatView.vue'),
    },
    {
      path: '/facts/:id',
      name: 'fact-details',
      component: () => import('../views/FactDetailsView.vue'),
      props: true,
    },
    {
      path: '/services/:serviceId/impact',
      name: 'impact-resolve',
      component: () => import('../views/ImpactResolveView.vue'),
      props: route => ({
        serviceId: String(route.params.serviceId),
        factIds: [route.query.factId].flat().filter((id): id is string => Boolean(id)),
      }),
    },
    {
      path: '/impact/resources/:id',
      name: 'resource-impact',
      component: () => import('../views/ImpactAnalysisView.vue'),
      props: true,
    },
    {
      path: '/map',
      name: 'landscape',
      component: () => import('../views/LandscapeView.vue'),
    },
    {
      path: '/operations',
      name: 'operations',
      component: () => import('../views/OperationsView.vue'),
    },
    {
      path: '/services',
      name: 'services',
      component: () => import('../views/ServicesView.vue'),
    },
    {
      path: '/services/discovery',
      name: 'discovery',
      component: () => import('../views/DiscoveryView.vue'),
      beforeEnter: () => session.value?.discoveryAdmin ? true : { name: 'services' },
    },
    {
      path: '/services/:id',
      name: 'service-details',
      component: () => import('../views/ServiceDetailsView.vue'),
      props: true,
    },
    {
      path: '/services/:id/apis',
      name: 'service-apis',
      component: () => import('../views/ServiceApisView.vue'),
      props: true,
    },
    {
      path: '/services/:id/tables',
      name: 'service-tables',
      component: () => import('../views/ServiceTablesView.vue'),
      props: true,
    },
    {
      path: '/services/:id/events',
      name: 'service-events',
      component: () => import('../views/ServiceEventsView.vue'),
      props: true,
    },
    {
      path: '/services/:id/dependencies',
      name: 'service-dependencies',
      component: () => import('../views/ServiceDependenciesView.vue'),
      props: true,
    },
    {
      path: '/settings',
      name: 'settings',
      component: () => import('../views/SettingsView.vue'),
    },
    {
      path: '/:pathMatch(.*)*',
      redirect: '/chat',
    },
  ],
  scrollBehavior(to) {
    // The catalog restores its scroll after its async rows are rendered.
    if (to.name === 'services' && window.history.state?.catalogPosition) return false
    return { top: 0 }
  },
})

/**
 * Nothing but the sign-in page renders before the backend has confirmed a
 * session. Guarding here rather than inside each view means a route added later
 * is protected by default, the same way the backend filter denies by default —
 * this only decides what is worth rendering, never what may be read.
 */
router.beforeEach(async (to) => {
  await ensureSession()

  if (to.meta.public) {
    return authenticated.value ? safeRedirect(to.query.redirect) ?? { name: 'chat' } : true
  }
  if (authenticated.value) return true

  return { name: 'login', query: { redirect: to.fullPath } }
})

export default router
