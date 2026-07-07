<script setup lang="ts">
import logoUrl from "./assets/logo.svg";
</script>

<template>
  <q-layout view="hHh lpR fFf">
    <q-header class="app-header text-white">
      <q-toolbar>
        <img :src="logoUrl" alt="akon" class="app-logo" />
        <q-toolbar-title class="app-title">akon</q-toolbar-title>
      </q-toolbar>
    </q-header>

    <q-page-container>
      <router-view />
    </q-page-container>

    <q-footer class="app-tabbar">
      <q-tabs no-caps active-color="primary" indicator-color="transparent">
        <q-route-tab to="/dashboard" icon="pie_chart" label="Dashboard" />
        <q-route-tab to="/history" icon="receipt_long" label="History" />
        <q-route-tab to="/add" icon="add_circle" label="Add" />
        <q-route-tab to="/tags" icon="sell" label="Tags" />
        <q-route-tab to="/settings" icon="settings" label="Settings" />
      </q-tabs>
    </q-footer>
  </q-layout>
</template>
