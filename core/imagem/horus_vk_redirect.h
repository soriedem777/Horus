// Hórus IA — desvia as chamadas diretas de Vulkan do ggml para o driver escolhido.
//
// Este arquivo é incluído à força (-include) só nos fontes do ggml-vulkan.
// O ggml faz quase tudo pelo "dispatcher" do vulkan.hpp, que é iniciado com
// vkGetInstanceProcAddr; as poucas funções chamadas direto estão aqui.
// Trocando o nome delas pelas versões horus_*, todo o Vulkan do motor passa a
// usar a biblioteca que o Hórus abriu: a do sistema, ou um driver de GPU
// customizado (Turnip/Qualcomm) carregado pelo libadrenotools.
//
// As versões horus_* ficam em horus_gpu.cpp.

#pragma once

#define vkGetInstanceProcAddr        horus_vkGetInstanceProcAddr
#define vkGetDeviceProcAddr          horus_vkGetDeviceProcAddr
#define vkGetPhysicalDeviceFeatures2 horus_vkGetPhysicalDeviceFeatures2
#define vkCmdCopyBuffer              horus_vkCmdCopyBuffer
