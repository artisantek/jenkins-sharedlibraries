def call(String helmChartName, String imageRepository, String imageTag, String kubernetesNamespace = 'prod', int slotReplicas = 2, String chartPath = 'helm') {
    def resolvedRepo = imageRepository
    def resolvedTag = imageTag?.trim()
    if (resolvedTag?.contains(':')) {
        def splitIdx = resolvedTag.lastIndexOf(':')
        resolvedRepo = resolvedTag.substring(0, splitIdx)
        resolvedTag = resolvedTag.substring(splitIdx + 1)
    }

    sh """
        set -e
        VALUES_JSON=\$(helm get values ${helmChartName} -n ${kubernetesNamespace} -o json 2>/dev/null || echo '{}')

        ACTIVE_SLOT=\$(echo "\$VALUES_JSON" | python3 -c 'import sys,json; d=json.load(sys.stdin) or {}; print((d.get("blueGreen") or {}).get("activeSlot") or "blue")')
        BLUE_TAG=\$(echo "\$VALUES_JSON" | python3 -c 'import sys,json; d=json.load(sys.stdin) or {}; print((((d.get("blueGreen") or {}).get("slots") or {}).get("blue") or {}).get("imageTag") or "")')
        BLUE_REPLICAS=\$(echo "\$VALUES_JSON" | python3 -c 'import sys,json; d=json.load(sys.stdin) or {}; r=(((d.get("blueGreen") or {}).get("slots") or {}).get("blue") or {}).get("replicas"); print(0 if r is None else r)')
        GREEN_TAG=\$(echo "\$VALUES_JSON" | python3 -c 'import sys,json; d=json.load(sys.stdin) or {}; print((((d.get("blueGreen") or {}).get("slots") or {}).get("green") or {}).get("imageTag") or "")')
        GREEN_REPLICAS=\$(echo "\$VALUES_JSON" | python3 -c 'import sys,json; d=json.load(sys.stdin) or {}; r=(((d.get("blueGreen") or {}).get("slots") or {}).get("green") or {}).get("replicas"); print(0 if r is None else r)')

        # First-time deployment (no live active slot yet): deploy directly to active slot
        if [ -z "\$BLUE_TAG" ] && [ -z "\$GREEN_TAG" ]; then
            TARGET_SLOT="blue"
            ACTIVE_SLOT="blue"
            BLUE_TAG="${resolvedTag}"
            BLUE_REPLICAS="${slotReplicas}"
            GREEN_REPLICAS="0"
        elif [ "\$ACTIVE_SLOT" = "blue" ] && [ -z "\$BLUE_TAG" ]; then
            TARGET_SLOT="blue"
            BLUE_TAG="${resolvedTag}"
            BLUE_REPLICAS="${slotReplicas}"
        elif [ "\$ACTIVE_SLOT" = "green" ] && [ -z "\$GREEN_TAG" ]; then
            TARGET_SLOT="green"
            GREEN_TAG="${resolvedTag}"
            GREEN_REPLICAS="${slotReplicas}"
        elif [ "\$ACTIVE_SLOT" = "blue" ]; then
            TARGET_SLOT="green"
            GREEN_TAG="${resolvedTag}"
            GREEN_REPLICAS="${slotReplicas}"
        else
            TARGET_SLOT="blue"
            BLUE_TAG="${resolvedTag}"
            BLUE_REPLICAS="${slotReplicas}"
        fi

        echo "Live activeSlot=\$ACTIVE_SLOT | Deploying ${resolvedRepo}:${resolvedTag} to slot=\$TARGET_SLOT"

        helm upgrade --install ${helmChartName} ${chartPath} \\
            --namespace ${kubernetesNamespace} --create-namespace \\
            -f ${chartPath}/values.yaml -f ${chartPath}/values/PROD.yaml \\
            --set blueGreen.activeSlot="\$ACTIVE_SLOT" \\
            --set blueGreen.slots.blue.imageRepository="${resolvedRepo}" \\
            --set blueGreen.slots.blue.imageTag="\$BLUE_TAG" \\
            --set blueGreen.slots.blue.replicas="\$BLUE_REPLICAS" \\
            --set blueGreen.slots.green.imageRepository="${resolvedRepo}" \\
            --set blueGreen.slots.green.imageTag="\$GREEN_TAG" \\
            --set blueGreen.slots.green.replicas="\$GREEN_REPLICAS" \\
            --wait --timeout 5m
    """
}
